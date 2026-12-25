/*
 * dwksu.c — DirtyWrap 的 KernelSU / SukiSU-Nova 管理接口（最小 JNI + CLI 共用实现）
 *
 * 协议来自 SukiSU-Nova v3.0.0 UAPI（KERNEL_SU_UAPI_VERSION 7）：
 *   - 应用进程被内核识别为 dynamic manager 后，setresuid 时内核会安装 anon_inode:[ksu_driver] fd
 *   - 之后 GET_INFO / GET_APP_PROFILE / SET_APP_PROFILE / NEW_GET_ALLOW_LIST / NEW_GET_DENY_LIST /
 *     GET_FEATURE / SET_FEATURE 都可直接 ioctl(fd, ...) 调用
 *
 * 注意：下面 ioctl 请求号必须与内核 uapi/supercall.h 完全一致（GET/SET_APP_PROFILE 等为
 * 无 size 的 _IOC 编号，不能自行用 _IOWR(struct) 计算）。
 */
#define _GNU_SOURCE
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <stdatomic.h>
#include <stdbool.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <unistd.h>

#ifndef __user
#define __user
#endif
#include <linux/types.h>

typedef uint8_t u8;
typedef uint16_t u16;
typedef uint32_t u32;
typedef uint64_t u64;

#define KSU_APP_PROFILE_VER 4
#define KSU_MAX_PACKAGE_NAME 256
#define KSU_MAX_GROUPS 32
#define KSU_SELINUX_DOMAIN 64

struct root_profile {
    int32_t uid;
    int32_t gid;
    u32 groups_count;
    int32_t groups[KSU_MAX_GROUPS];
    struct {
        u64 effective;
        u64 permitted;
        u64 inheritable;
    } capabilities;
    char selinux_domain[KSU_SELINUX_DOMAIN];
    int32_t namespaces;
    u64 flags;
};

struct non_root_profile {
    bool umount_modules;
};

struct app_profile {
    u32 version;
    char key[KSU_MAX_PACKAGE_NAME];
    int32_t curr_uid;
    bool allow_su;
    union {
        struct {
            bool use_default;
            char template_name[KSU_MAX_PACKAGE_NAME];
            struct root_profile profile;
        } rp_config;
        struct {
            bool use_default;
            struct non_root_profile profile;
        } nrp_config;
    };
};

struct ksu_get_info_cmd {
    u32 version;
    u32 flags;
    u32 features;
    u32 uapi_version;
};

struct ksu_get_app_profile_cmd {
    struct app_profile profile;
};

struct ksu_set_app_profile_cmd {
    struct app_profile profile;
};

struct ksu_get_feature_cmd {
    u32 feature_id;
    u64 value;
    u8 supported;
};

struct ksu_set_feature_cmd {
    u32 feature_id;
    u64 value;
};

#define KSU_IOCTL_GET_INFO _IOR('K', 2, struct ksu_get_info_cmd)
#define KSU_IOCTL_NEW_GET_ALLOW_LIST _IOWR('K', 6, struct ksu_new_get_allow_list_cmd)
#define KSU_IOCTL_NEW_GET_DENY_LIST _IOWR('K', 7, struct ksu_new_get_allow_list_cmd)
#define KSU_IOCTL_GET_APP_PROFILE _IOC(_IOC_READ | _IOC_WRITE, 'K', 11, 0)
#define KSU_IOCTL_SET_APP_PROFILE _IOC(_IOC_WRITE, 'K', 12, 0)
#define KSU_IOCTL_GET_FEATURE _IOC(_IOC_READ | _IOC_WRITE, 'K', 13, 0)
#define KSU_IOCTL_SET_FEATURE _IOC(_IOC_WRITE, 'K', 14, 0)

#define KSU_FEATURE_KERNEL_UMOUNT 1
#define KSU_FEATURE_SELINUX_HIDE 4
#define KSU_FEATURE_MOUNT_HIDE 16
#define KSU_FEATURE_AVC_SPOOF 10003

#define KSU_LIST_CAP 512
#define KSU_LIST_MAX_CAP 16384

/* 与内核 ksu_new_get_allow_list_cmd 布局一致：count/total_count/柔性数组 uids[] */
struct ksu_new_get_allow_list_cmd {
    u16 count;
    u16 total_count;
    u32 uids[];
};

/* ------------------------------------------------------------------ */
/* 基础协议实现（返回 0 成功，负值为 -errno）                          */
/* ------------------------------------------------------------------ */

static _Atomic int g_ksu_driver_fd = -1;

static int ksu_fd_matches_driver(int fd) {
    if (fd < 0) return 0;
    char path[64], target[256];
    snprintf(path, sizeof(path), "/proc/self/fd/%d", fd);
    ssize_t n = readlink(path, target, sizeof(target) - 1);
    if (n <= 0) return 0;
    target[n] = '\0';
    return strcmp(target, "anon_inode:[ksu_driver]") == 0;
}

static int ksu_open_driver_fd(void) {
    int cached = atomic_load(&g_ksu_driver_fd);
    if (ksu_fd_matches_driver(cached)) return cached;
    DIR *d = opendir("/proc/self/fd");
    if (!d) return -1;
    int found = -1;
    struct dirent *e;
    char path[64], target[256];
    while ((e = readdir(d)) != NULL) {
        if (e->d_name[0] == '.') continue;
        snprintf(path, sizeof(path), "/proc/self/fd/%s", e->d_name);
        ssize_t n = readlink(path, target, sizeof(target) - 1);
        if (n <= 0) continue;
        target[n] = '\0';
        if (strcmp(target, "anon_inode:[ksu_driver]") == 0) {
            found = atoi(e->d_name);
            break;
        }
    }
    closedir(d);
    if (found >= 0) atomic_store(&g_ksu_driver_fd, found);
    return found;
}

struct ksu_info {
    int found;
    int fd;
    u32 version;
    u32 flags;
    u32 features;
    u32 uapi_version;
};

static int ksu_probe(struct ksu_info *out) {
    memset(out, 0, sizeof(*out));
    out->fd = ksu_open_driver_fd();
    if (out->fd < 0) return -ENODEV;
    out->found = 1;
    struct ksu_get_info_cmd cmd;
    memset(&cmd, 0, sizeof(cmd));
    if (ioctl(out->fd, KSU_IOCTL_GET_INFO, &cmd) != 0) return -errno;
    out->version = cmd.version;
    out->flags = cmd.flags;
    out->features = cmd.features;
    out->uapi_version = cmd.uapi_version;
    return 0;
}

struct ksu_profile_view {
    int exists;      /* 0 = kernel 中没有该 uid 的 profile */
    int allow_su;
    int umount_modules;
    int use_default;
};

static int ksu_get_profile(int fd, const char *key, int uid, struct ksu_profile_view *out) {
    memset(out, 0, sizeof(*out));
    if (strlen(key) >= KSU_MAX_PACKAGE_NAME) return -EINVAL;
    struct ksu_get_app_profile_cmd cmd;
    memset(&cmd, 0, sizeof(cmd));
    cmd.profile.version = KSU_APP_PROFILE_VER;
    snprintf(cmd.profile.key, sizeof(cmd.profile.key), "%s", key);
    cmd.profile.curr_uid = uid;
    if (ioctl(fd, KSU_IOCTL_GET_APP_PROFILE, &cmd) != 0) {
        int e = errno;
        if (e == ENOENT) return 0; /* 无 profile → 使用系统默认非 root 策略 */
        return -e;
    }
    out->exists = 1;
    out->allow_su = cmd.profile.allow_su ? 1 : 0;
    if (cmd.profile.allow_su) {
        out->use_default = cmd.profile.rp_config.use_default ? 1 : 0;
        out->umount_modules = 0;
    } else {
        out->use_default = cmd.profile.nrp_config.use_default ? 1 : 0;
        out->umount_modules = (cmd.profile.nrp_config.use_default ? 0 : (cmd.profile.nrp_config.profile.umount_modules ? 1 : 0));
    }
    return 0;
}

/*
 * allow_su=true : 允许该应用申请/使用 su（默认 root profile）
 * allow_su=false: 非 root profile；hide=true 时启用 umount_modules（对该应用卸载模块挂载）
 */
static int ksu_set_profile(int fd, const char *key, int uid, int allow_su, int hide) {
    if (strlen(key) >= KSU_MAX_PACKAGE_NAME) return -EINVAL;
    struct ksu_set_app_profile_cmd cmd;
    memset(&cmd, 0, sizeof(cmd));
    struct app_profile *p = &cmd.profile;
    p->version = KSU_APP_PROFILE_VER;
    snprintf(p->key, sizeof(p->key), "%s", key);
    p->curr_uid = uid;
    p->allow_su = allow_su ? true : false;
    if (allow_su) {
        p->rp_config.use_default = true;
        p->rp_config.profile.uid = 0;
        p->rp_config.profile.gid = 0;
        p->rp_config.profile.groups_count = 0;
        p->rp_config.profile.capabilities.effective = 0;
        p->rp_config.profile.capabilities.permitted = 0;
        p->rp_config.profile.capabilities.inheritable = 0;
        snprintf(p->rp_config.profile.selinux_domain, sizeof(p->rp_config.profile.selinux_domain), "u:r:ksu:s0");
        p->rp_config.profile.namespaces = 0;
        p->rp_config.profile.flags = 0;
    } else {
        p->nrp_config.use_default = false;
        p->nrp_config.profile.umount_modules = hide ? true : false;
    }
    if (ioctl(fd, KSU_IOCTL_SET_APP_PROFILE, &cmd) != 0) return -errno;
    return 0;
}

static int ksu_read_uid_list_dynamic(int fd, int allow, u32 **out_buf, int *total_out) {
    int cap = KSU_LIST_CAP;
    int ioctl_nr = allow ? KSU_IOCTL_NEW_GET_ALLOW_LIST : KSU_IOCTL_NEW_GET_DENY_LIST;
    for (int attempt = 0; attempt < 2; attempt++) {
        struct ksu_new_get_allow_list_cmd *cmd =
            calloc(1, sizeof(struct ksu_new_get_allow_list_cmd) + sizeof(u32) * (size_t) cap);
        if (!cmd) return -ENOMEM;
        cmd->count = (u16) cap;
        cmd->total_count = 0;
        if (ioctl(fd, ioctl_nr, cmd) != 0) {
            int e = errno;
            free(cmd);
            return -e;
        }
        int total = cmd->total_count;
        if (attempt == 0 && total > cap && cap < KSU_LIST_MAX_CAP) {
            free(cmd);
            cap = total > KSU_LIST_MAX_CAP ? KSU_LIST_MAX_CAP : total;
            continue;
        }
        int n = cmd->count;
        if (n > cap) n = cap;
        u32 *buf = (u32 *) malloc(sizeof(u32) * (size_t) (n > 0 ? n : 1));
        if (!buf) {
            free(cmd);
            return -ENOMEM;
        }
        for (int i = 0; i < n; i++) buf[i] = cmd->uids[i];
        if (total_out) *total_out = total;
        *out_buf = buf;
        free(cmd);
        return n;
    }
    return -EIO;
}

static int ksu_get_feature(int fd, u32 id, u64 *value, int *supported) {
    struct ksu_get_feature_cmd cmd;
    memset(&cmd, 0, sizeof(cmd));
    cmd.feature_id = id;
    if (ioctl(fd, KSU_IOCTL_GET_FEATURE, &cmd) != 0) {
        int e = errno;
        *value = 0;
        *supported = 0;
        return -e;
    }
    *value = cmd.value;
    *supported = (cmd.supported & 1) ? 1 : 0;
    return 0;
}

static int ksu_set_feature(int fd, u32 id, u64 value) {
    struct ksu_set_feature_cmd cmd;
    memset(&cmd, 0, sizeof(cmd));
    cmd.feature_id = id;
    cmd.value = value;
    if (ioctl(fd, KSU_IOCTL_SET_FEATURE, &cmd) != 0) return -errno;
    return 0;
}

/* ------------------------------------------------------------------ */
/* JNI 导出                                                            */
/* ------------------------------------------------------------------ */
#ifndef DWKSU_CLI
#include <jni.h>

static jintArray new_int_array(JNIEnv *env, const jint *vals, int n) {
    jintArray arr = (*env)->NewIntArray(env, n);
    if (arr) (*env)->SetIntArrayRegion(env, arr, 0, n, vals);
    return arr;
}

static jlongArray new_long_array(JNIEnv *env, const jlong *vals, int n) {
    jlongArray arr = (*env)->NewLongArray(env, n);
    if (arr) (*env)->SetLongArrayRegion(env, arr, 0, n, vals);
    return arr;
}

JNIEXPORT jintArray JNICALL
Java_com_dirtywrap_app_core_KsuNative_nativeInfo(JNIEnv *env, jobject thiz) {
    (void) thiz;
    struct ksu_info info;
    int rc = ksu_probe(&info);
    jint vals[6] = { info.found, info.fd, (jint) info.version, (jint) info.flags, (jint) info.features, (jint) info.uapi_version };
    if (rc != 0) vals[1] = rc;
    return new_int_array(env, vals, 6);
}

JNIEXPORT jintArray JNICALL
Java_com_dirtywrap_app_core_KsuNative_nativeGetAppProfile(JNIEnv *env, jobject thiz, jstring jkey, jint uid) {
    (void) thiz;
    jint vals[5] = { ENODEV, 0, 0, 0, 0 };
    int fd = ksu_open_driver_fd();
    if (fd < 0) return new_int_array(env, vals, 5);
    if (!jkey) { vals[0] = EINVAL; return new_int_array(env, vals, 5); }
    const char *key = (*env)->GetStringUTFChars(env, jkey, NULL);
    if (!key) { vals[0] = EINVAL; return new_int_array(env, vals, 5); }
    struct ksu_profile_view v;
    int rc = ksu_get_profile(fd, key, uid, &v);
    (*env)->ReleaseStringUTFChars(env, jkey, key);
    if (rc != 0) { vals[0] = abs(rc); return new_int_array(env, vals, 5); }
    vals[0] = 0;
    vals[1] = v.exists;
    vals[2] = v.allow_su;
    vals[3] = v.umount_modules;
    vals[4] = v.use_default;
    return new_int_array(env, vals, 5);
}

JNIEXPORT jint JNICALL
Java_com_dirtywrap_app_core_KsuNative_nativeSetAppProfile(JNIEnv *env, jobject thiz, jstring jkey, jint uid, jboolean allowSu, jboolean hide) {
    (void) thiz;
    int fd = ksu_open_driver_fd();
    if (fd < 0) return -ENODEV;
    if (!jkey) return -EINVAL;
    const char *key = (*env)->GetStringUTFChars(env, jkey, NULL);
    if (!key) return -EINVAL;
    int rc = ksu_set_profile(fd, key, uid, allowSu ? 1 : 0, hide ? 1 : 0);
    (*env)->ReleaseStringUTFChars(env, jkey, key);
    return rc;
}

static jintArray read_uid_list_jni(JNIEnv *env, int allow) {
    int fd = ksu_open_driver_fd();
    if (fd < 0) return NULL;
    u32 *uids = NULL;
    int total = 0;
    int n = ksu_read_uid_list_dynamic(fd, allow, &uids, &total);
    if (n < 0 || !uids) {
        free(uids);
        return NULL;
    }
    jint *vals = (jint *) malloc(sizeof(jint) * (size_t) (n > 0 ? n : 1));
    if (!vals) {
        free(uids);
        return NULL;
    }
    for (int i = 0; i < n; i++) vals[i] = (jint) uids[i];
    free(uids);
    jintArray arr = new_int_array(env, vals, n);
    free(vals);
    return arr;
}

JNIEXPORT jintArray JNICALL
Java_com_dirtywrap_app_core_KsuNative_nativeGetAllowList(JNIEnv *env, jobject thiz) {
    (void) thiz;
    return read_uid_list_jni(env, 1);
}

JNIEXPORT jintArray JNICALL
Java_com_dirtywrap_app_core_KsuNative_nativeGetDenyList(JNIEnv *env, jobject thiz) {
    (void) thiz;
    return read_uid_list_jni(env, 0);
}

JNIEXPORT jlongArray JNICALL
Java_com_dirtywrap_app_core_KsuNative_nativeGetFeature(JNIEnv *env, jobject thiz, jint id) {
    (void) thiz;
    int fd = ksu_open_driver_fd();
    if (fd < 0) {
        jlong vals[3] = { ENODEV, 0, 0 };
        return new_long_array(env, vals, 3);
    }
    u64 value = 0;
    int supported = 0;
    int rc = ksu_get_feature(fd, (u32) id, &value, &supported);
    jlong vals[3] = { rc == 0 ? 0 : abs(rc), (jlong) value, supported };
    return new_long_array(env, vals, 3);
}

JNIEXPORT jint JNICALL
Java_com_dirtywrap_app_core_KsuNative_nativeSetFeature(JNIEnv *env, jobject thiz, jint id, jboolean enabled) {
    (void) env;
    (void) thiz;
    int fd = ksu_open_driver_fd();
    if (fd < 0) return -ENODEV;
    return ksu_set_feature(fd, (u32) id, enabled ? 1 : 0);
}
#else
static void print_profile(const char *pkg, int uid) {
    struct ksu_info info;
    int rc = ksu_probe(&info);
    if (rc != 0) { printf("probe failed: %d\n", rc); return; }
    struct ksu_profile_view v;
    rc = ksu_get_profile(info.fd, pkg, uid, &v);
    printf("profile pkg=%s uid=%d rc=%d exists=%d allowSu=%d umount=%d useDefault=%d\n", pkg, uid, rc, v.exists, v.allow_su, v.umount_modules, v.use_default);
}
int main(int argc, char **argv) {
    struct ksu_info info;
    int rc = ksu_probe(&info);
    printf("dwksu probe: rc=%d found=%d fd=%d version=%u flags=0x%x features=0x%x uapi=%u\n", rc, info.found, info.fd, info.version, info.flags, info.features, info.uapi_version);
    if (rc != 0) return 1;
    u32 *uids = NULL;
    int total = 0;
    int n = ksu_read_uid_list_dynamic(info.fd, 1, &uids, &total);
    printf("allow list: n=%d total=%d:", n, total);
    for (int i = 0; i < n; i++) printf(" %u", uids[i]);
    printf("\n");
    free(uids);
    uids = NULL;
    n = ksu_read_uid_list_dynamic(info.fd, 0, &uids, &total);
    printf("deny(non-root profile) list: n=%d total=%d:", n, total);
    for (int i = 0; i < n; i++) printf(" %u", uids[i]);
    printf("\n");
    free(uids);
    u32 ids[] = { 1, 4, 16, 10003 };
    for (unsigned i = 0; i < sizeof(ids) / sizeof(ids[0]); i++) {
        u64 value = 0; int sup = 0;
        rc = ksu_get_feature(info.fd, ids[i], &value, &sup);
        printf("feature %u: rc=%d value=%llu supported=%d\n", ids[i], rc, (unsigned long long) value, sup);
    }
    if (argc >= 2 && strcmp(argv[1], "get") == 0 && argc >= 4) {
        print_profile(argv[2], atoi(argv[3]));
    } else if (argc >= 2 && strcmp(argv[1], "setfeat") == 0 && argc >= 4) {
        rc = ksu_set_feature(info.fd, (u32) atoi(argv[2]), (u64) atoi(argv[3]));
        printf("setfeat rc=%d\n", rc);
    } else if (argc >= 5 && strcmp(argv[1], "set") == 0) {
        rc = ksu_set_profile(info.fd, argv[2], atoi(argv[3]), atoi(argv[4]), argc >= 6 ? atoi(argv[5]) : 0);
        printf("set profile pkg=%s uid=%s allowSu=%s hide=%s rc=%d\n", argv[2], argv[3], argv[4], argc >= 6 ? argv[5] : "0", rc);
        print_profile(argv[2], atoi(argv[3]));
    }
    return 0;
}
#endif
