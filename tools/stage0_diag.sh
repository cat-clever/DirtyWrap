#!/system/bin/sh
# DirtyWrap Stage 0 诊断脚本（面向 uid 2000 的 adb shell / Shizuku shell）
#
# 用法：
#   adb push tools/stage0_diag.sh /data/local/tmp/stage0_diag.sh
#   adb shell sh /data/local/tmp/stage0_diag.sh              # 只读检查
#   adb shell sh /data/local/tmp/stage0_diag.sh --trigger    # 只读检查 + 复现触发命令并观察状态
#   adb shell sh /data/local/tmp/stage0_diag.sh --exec-test  # 只读检查 + 执行探针（测完请重启）
#
# 读取的偏移与端口来自日志：/system/bin/iptables @ 0x28000，载荷 1944 字节，监听 127.0.0.1:45678。
MODE="$1"
TARGET=/system/bin/iptables
AUTH=/data/local/tmp/dwroot/iptables.auth
PORT_HEX=B26E
PAGE=4096
SKIP_PAGES=40            # 40 * 4096 = 0x28000

say() { echo; echo "===== $* ====="; }
listener_count() { cat /proc/net/tcp /proc/net/tcp6 2>/dev/null | grep -ci "$PORT_HEX"; }
state_line() {
    echo "  wifi_on=$(settings get global wifi_on) airplane_mode_on=$(settings get global airplane_mode_on) listener_lines=$(listener_count)"
}

say "0. 身份 / 系统 / 安全状态"
id
echo "selinux: $(getenforce 2>/dev/null)"
echo "kernel : $(uname -r)"
echo "android: $(getprop ro.build.version.release) sdk=$(getprop ro.build.version.sdk) patch=$(getprop ro.build.version.security_patch)"
echo "model  : $(getprop ro.product.model) / $(getprop ro.product.device)"
echo "page   : $(getconf PAGE_SIZE 2>/dev/null) bytes"

say "1. iptables 系列文件（看 inode 是否相同、symlink 指向哪里）"
ls -li /system/bin/iptables /system/bin/ip6tables /system/bin/iptables-restore \
       /system/bin/ip6tables-restore /system/bin/xtables-nft-multi \
       /system/bin/xtables-legacy-multi 2>&1
for f in /system/bin/iptables /system/bin/iptables-restore \
         /system/bin/ip6tables /system/bin/ip6tables-restore; do
    [ -e "$f" ] && echo "$f -> $(readlink -f "$f" 2>/dev/null)"
done

say "2. 内核相关的模块 / 接口"
grep -E ' (tls|nf_tables|ip_tables|iptable_filter|ip6_tables|x_tables|xt_TCPMSS) ' /proc/modules 2>&1
ls /sys/module/tls 2>&1 | tr '\n' ' '; echo
echo "kallsyms 可读性（route=unknown 只是读不到符号表，与 Stage 0 无关）:"
head -c 120 /proc/kallsyms 2>&1 | head -n 1

say "3. dwroot 状态目录（快照 / 认证 token）"
ls -la /data/local/tmp/dwroot/ 2>&1

say "4. 补丁页当前内容（不重启应仍保留；重启后恢复原字节）"
if [ -f "$AUTH" ]; then
    echo "auth token : $(od -An -tx1 -N 16 "$AUTH" 2>/dev/null | tr -d '\n')"
else
    echo "auth token : $AUTH 不存在"
fi
echo "page@0x28000: $(dd if="$TARGET" bs=$PAGE skip=$SKIP_PAGES count=1 2>/dev/null | od -An -tx1 -N 32 | tr -d '\n')"
echo "  判读：前 16 字节应等于 auth token，紧接着应为 02 00 b2 6e 7f 00 00 01（127.0.0.1:45678 的 sockaddr）。"
echo "        若看到的是原始指令字节 —— 页缓存已不在补丁状态（说明重启过，或补丁被回收）。"

say "5. 45678 是否在监听 / iptables 与 netd 进程"
if [ "$(listener_count)" = "0" ]; then
    echo "45678 未监听"
else
    echo "45678 有监听："
    cat /proc/net/tcp /proc/net/tcp6 2>/dev/null | grep -i "$PORT_HEX"
fi
ps -A 2>/dev/null | grep -iE 'iptables|netd' | grep -v grep || echo "(没有相关进程)"

say "6. 最近的 netd / iptables / avc 日志（logcat 最后 400 行，可能因权限为空）"
logcat -d -t 400 2>/dev/null | grep -iE 'iptables|avc: *denied|netd.*(fork|exec|crash)' | tail -n 20 || true

case "$MODE" in
--trigger)
    say "7. 触发测试：逐条执行 setup 内部用到的 4 条命令（显示 stderr 与返回码，每步等 3 秒）"
    S_WIFI="$(settings get global wifi_on)"
    S_AIR="$(settings get global airplane_mode_on)"
    echo "初始: wifi_on=$S_WIFI airplane_mode_on=$S_AIR"
    for c in "svc wifi disable" "svc wifi enable" \
             "cmd connectivity airplane-mode enable" "cmd connectivity airplane-mode disable"; do
        echo "--- $c"
        sh -c "$c"
        echo "  rc=$?"
        sleep 3
        state_line
    done
    echo "--- 进程 / 监听"
    ps -A 2>/dev/null | grep -iE 'iptables|netd' | grep -v grep || true
    echo "--- 触发期间新增的 avc denied（最后 60 行）"
    logcat -d -t 60 2>/dev/null | grep -iE 'avc: *denied|iptables' | tail -n 12 || true
    echo "--- 恢复初始 wifi/airplane 状态"
    case "$S_WIFI" in 1) svc wifi enable >/dev/null 2>&1 ;; 0) svc wifi disable >/dev/null 2>&1 ;; esac
    case "$S_AIR"  in 1) cmd connectivity airplane-mode enable >/dev/null 2>&1 ;; 0) cmd connectivity airplane-mode disable >/dev/null 2>&1 ;; esac
    ;;
--exec-test)
    say "7. 执行探针：以 shell 身份直接执行 $TARGET -L（stdin=/dev/null）"
    echo "如果补丁页对 exec 生效，载荷会以 shell(uid 2000) 身份起来并在 127.0.0.1:45678 监听。"
    echo "它不会给出 root（setuid(0) 会失败），只能回答 'P' 探活；测完请重启设备，再重新跑 setup。"
    ("$TARGET" -L </dev/null >/dev/null 2>&1 &) 2>/dev/null
    sleep 2
    state_line
    ps -A 2>/dev/null | grep -i iptables | grep -v grep || echo "(没有 iptables 进程留在后台)"
    ;;
"")
    ;;
*)
    echo
    echo "未知参数: $MODE（可用: --trigger / --exec-test）"
    ;;
esac
