#!/usr/bin/env python3
"""构建 KernelSU Preload 引擎（CVE-2026-43499-root-KernelSU）的随包产物。

上游：https://github.com/woshimaniubi8/CVE-2026-43499-root-KernelSU
用法：
  KSU_SRC=/path/to/CVE-2026-43499-root-KernelSU \
  ANDROID_NDK_HOME=/path/to/android-ndk \
  python3 tools/build_ksupreload.py

产出（相对项目根目录）：
  app/src/main/jniLibs/arm64-v8a/libdwksup_<target>.so      每个可构建目标的轻量 preload.so
  app/src/main/assets/engines/ksupreload/index.json         目标索引（仅含已知确切指纹的目标：指纹 / 设备代号 / 库名）
  app/src/main/assets/engines/ksupreload/LICENSE            上游 GPL-3.0 许可证

说明：
  - preload.so 以 ksud 桩（src/ksud_blob.S 的 embedded_ksud_start/end 零长度）编译，文件从 ~4.6MB 降到 ~128KB；
    App 运行时会先把项目统一的 SukiSU-Nova ksud（jniLibs/arm64-v8a/libdwksud.so，与 libdwroot.so 内嵌者同源）
    暂存到 /data/local/tmp/dw_engine/ksupreload/ksud，并设置
    KSUD_DST=该路径 + KSUD_SKIP_WRITE=1，上游 preload.c 的既有分支会跳过写内嵌 blob 直接 exec 该文件。
  - 上游 42 个 src/targets/<target> 中，部分参考目标（blazer/frankel/mustang/rango/stallion 等）的 target.h
    缺少 PSELECT_WAITER_WORD_SHIFT 等必要宏，上游源码本身无法编译，本脚本会跳过并在最后列出，不生成索引条目。
  - 上游参考目标 beryl / rodin 的 BUILD_FINGERPRINT 为 "unknown"，与本仓库「只按精确指纹匹配、不按设备代号盲跑」
    的安全策略冲突，同样跳过不随包（偏移与具体内核/ROM 绑定，不能盲跑）。
  - 上游 Pixel 9 系列目标的 main.c 没有定义 opt_disabled_selinux / opt_keep_selinux_context / opt_patch_self，
    而公共 root.c 以强 extern 引用，缺失会在 linker64 加载时报 cannot locate symbol。STUB 为它们提供 weak 默认值
    1 / 0 / 1（与上游 src/main.c 的 env 默认一致），duchamp 自带的强定义会覆盖 weak；每个产物构建后还用
    llvm-readelf --dyn-syms 校验，存在非 @LIB* 版本化未定义符号的目标直接拒绝输出。
  - 上游 duchamp 的 BUILD_FINGERPRINT 中 build 号 15430684 与 Pixel 9 CP2A.260605.012 完全相同，疑似模板拼接，
    无法核实真实 HyperOS 3 指纹，暂不随包（见 BLOCKED_TARGETS）。
"""
import argparse
import json
import os
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile

STUB = """/* stub: 本构建不内嵌 ksud，运行时由 App 预置并以 KSUD_SKIP_WRITE=1 复用 */
.section .data
.balign 4
.weak opt_disabled_selinux
.weak opt_keep_selinux_context
.weak opt_patch_self
.type opt_disabled_selinux, %object
.type opt_keep_selinux_context, %object
.type opt_patch_self, %object
.size opt_disabled_selinux, 4
.size opt_keep_selinux_context, 4
.size opt_patch_self, 4
opt_disabled_selinux:
.word 1
opt_keep_selinux_context:
.word 0
opt_patch_self:
.word 1

.section .rodata
.global embedded_ksud_start
.global embedded_ksud_end
.balign 16
embedded_ksud_start:
embedded_ksud_end:
.byte 0
"""

HOST_TAG = "darwin-x86_64" if sys.platform == "darwin" else "linux-x86_64"

# 上游指纹不可信、暂不随包的目标：target -> 原因
BLOCKED_TARGETS = {
    "duchamp": "上游 BUILD_FINGERPRINT 的 build 号与 Pixel 9 CP2A.260605.012 相同，疑似模板拼接，无法核实，不随包",
}

ALLOWED_UND_RE = re.compile(r"@LIB[A-Z0-9_]*$")


def find_toolchain(ndk_root: str) -> str:
    root = pathlib.Path(ndk_root).expanduser()
    cand = root / "toolchains" / "llvm" / "prebuilt" / HOST_TAG
    if not (cand / "bin").is_dir():
        raise SystemExit(f"NDK toolchain not found: {cand}")
    return str(cand)


def undefined_symbol_violations(readelf: str, so: pathlib.Path) -> list[str]:
    """返回不可接受的未定义动态符号：仅接受带 @LIB* 版本后缀的系统库符号。"""
    proc = subprocess.run([readelf, "--dyn-syms", str(so)], capture_output=True, text=True)
    if proc.returncode != 0:
        return [f"llvm-readelf failed: {proc.stderr.strip()[:120]}"]
    bad: list[str] = []
    for line in proc.stdout.splitlines():
        parts = line.split()
        if len(parts) >= 8 and parts[6] == "UND":
            name = parts[7]
            if name and not ALLOWED_UND_RE.search(name):
                bad.append(name)
    return bad


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--src", default=os.environ.get("KSU_SRC", ""), help="上游仓库本地检出目录")
    ap.add_argument("--ndk", default=os.environ.get("ANDROID_NDK_HOME", ""), help="Android NDK 根目录")
    ap.add_argument("--api", default="35", help="Android API level（make API=）")
    ap.add_argument("--project-root", default=str(pathlib.Path(__file__).resolve().parent.parent))
    args = ap.parse_args()

    if not args.src or not pathlib.Path(args.src).is_dir():
        raise SystemExit("请用 --src 或环境变量 KSU_SRC 指定上游仓库检出目录")
    if not args.ndk:
        raise SystemExit("请用 --ndk 或环境变量 ANDROID_NDK_HOME 指定 Android NDK 根目录")

    toolchain = find_toolchain(args.ndk)
    project_root = pathlib.Path(args.project_root).resolve()
    jni_dir = project_root / "app/src/main/jniLibs/arm64-v8a"
    assets_dir = project_root / "app/src/main/assets/engines/ksupreload"

    work = pathlib.Path(tempfile.mkdtemp(prefix="ksupreload-build-"))
    try:
        repo = work / "repo"
        shutil.copytree(args.src, repo)
        # 保留 build/embed/ksud（Makefile 的依赖），清掉其它旧构建产物
        build_dir = repo / "build"
        if build_dir.is_dir():
            for child in build_dir.iterdir():
                if child.name != "embed":
                    if child.is_dir() and not child.is_symlink():
                        shutil.rmtree(child)
                    else:
                        child.unlink()
        (repo / "src/ksud_blob.S").write_text(STUB, encoding="utf-8")

        # 仅作为 Makefile 的依赖存在；本构建不把它打进 APK（运行时复用项目统一的 libdwksud.so）。
        embed_ksud = repo / "build/embed/ksud"
        if not embed_ksud.is_file():
            raise SystemExit(f"缺少上游预构建的 {embed_ksud}（请确认检出完整）")

        targets_root = repo / "src/targets"
        all_targets = sorted(
            p.name for p in targets_root.iterdir() if (p / "target.h").is_file()
        )
        out_root = work / "out"
        out_root.mkdir(parents=True, exist_ok=True)
        logs_dir = work / "logs"
        logs_dir.mkdir(parents=True, exist_ok=True)

        entries = []
        skipped = []
        used_libs: dict[str, str] = {}
        readelf = os.path.join(toolchain, "bin", "llvm-readelf")
        for target in all_targets:
            th = (targets_root / target / "target.h").read_text(errors="ignore")
            var = re.search(r'#define\s+BUILD_VARIANT_LABEL\s+"([^"]+)"', th)
            fp = re.search(r'#define\s+BUILD_FINGERPRINT\s+"([^"]+)"', th)
            if not var or not fp:
                skipped.append((target, "target.h 缺少 BUILD_VARIANT_LABEL / BUILD_FINGERPRINT"))
                continue
            fingerprint = fp.group(1).strip()
            if not fingerprint or fingerprint.lower() == "unknown":
                skipped.append((target, "BUILD_FINGERPRINT 未知，不随包（只做精确指纹匹配）"))
                continue
            if target in BLOCKED_TARGETS:
                skipped.append((target, BLOCKED_TARGETS[target]))
                continue
            sanitized = re.sub(r"[^A-Za-z0-9_]", "_", target)
            lib_name = f"libdwksup_{sanitized}.so"
            if lib_name in used_libs:
                skipped.append((target, f"库名冲突 {lib_name}（已由 {used_libs[lib_name]} 使用）"))
                continue
            outdir = out_root / target
            log = logs_dir / f"{target}.log"
            cmd = [
                "make", f"PROJECT={target}", f"NDK_TOOLCHAIN={toolchain}",
                f"API={args.api}", f"OUTDIR={outdir}", "-j2",
            ]
            with open(log, "wb") as lf:
                proc = subprocess.run(cmd, cwd=str(repo), stdout=lf, stderr=subprocess.STDOUT)
            so = outdir / "preload.so"
            if proc.returncode != 0 or not so.is_file():
                err = ""
                try:
                    for line in log.read_text(errors="ignore").splitlines():
                        if "error:" in line:
                            err = line.strip()
                            break
                except OSError:
                    pass
                skipped.append((target, err))
                continue

            bad_syms = undefined_symbol_violations(readelf, so)
            if bad_syms:
                skipped.append((target, f"存在未解析动态符号，拒绝产物: {', '.join(bad_syms[:6])}"))
                continue

            used_libs[lib_name] = target
            shutil.copyfile(so, outdir / lib_name)
            entries.append({
                "target": target,
                "variant": var.group(1),
                "fingerprint": fingerprint,
                "device": target.split("-")[0],
                "lib": lib_name,
                "size": so.stat().st_size,
                "_src": str(outdir / lib_name),
            })

        if not entries:
            raise SystemExit("没有任何目标构建成功")

        # 先做忽略大小写的重复指纹校验（与运行时 matchKsupTarget 一致），避免失败时已破坏 jni_dir
        fps = {}
        for e in entries:
            fps.setdefault(e["fingerprint"].lower(), []).append(e["target"])
        dups = {k: v for k, v in fps.items() if len(v) > 1 and k != "unknown"}
        if dups:
            raise SystemExit(f"存在重复指纹，拒绝生成索引：{dups}")

        # 写入项目
        jni_dir.mkdir(parents=True, exist_ok=True)
        assets_dir.mkdir(parents=True, exist_ok=True)
        # 清掉旧的 ksupreload 产物，避免残留已移除目标的库
        for old in jni_dir.glob("libdwksup_*.so"):
            old.unlink()
        # 清理早期版本遗留的独立 ksud（现已复用统一的 libdwksud.so：
        # 由 app/build.gradle.kts 的 ExtractDwksudTask 在构建时从 libdwroot.so 内嵌数据抽出到生成目录）
        old_ksud = jni_dir / "libdwksupreload_ksud.so"
        if old_ksud.exists():
            old_ksud.unlink()
        for e in entries:
            dst = jni_dir / e["lib"]
            shutil.copyfile(e.pop("_src"), dst)
            os.chmod(dst, 0o755)
        lic = repo / "LICENSE"
        if lic.is_file():
            shutil.copyfile(lic, assets_dir / "LICENSE")

        index = {
            "version": 1,
            "source": "woshimaniubi8/CVE-2026-43499-root-KernelSU",
            "note": "preload.so built with ksud stub; App pre-stages the unified jniLibs/arm64-v8a/libdwksud.so and reuses it via KSUD_DST + KSUD_SKIP_WRITE=1; only targets with a known exact fingerprint are shipped",
            "targets": entries,
        }
        (assets_dir / "index.json").write_text(
            json.dumps(index, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
        )

        print(f"built {len(entries)} targets -> {jni_dir}")
        for e in entries:
            print(f"  {e['target']}  ({e['size']} bytes)  {e['fingerprint']}")
        if skipped:
            print(f"skipped {len(skipped)} targets (unbuildable or unknown fingerprint):")
            for t, why in skipped:
                print(f"  {t}  {why}")
        print("ksud -> 复用构建时由 ExtractDwksudTask 生成的 libdwksud.so（从 libdwroot.so 内嵌数据抽出），不单独打包")
        print(f"index -> {assets_dir / 'index.json'}")
        return 0
    finally:
        shutil.rmtree(work, ignore_errors=True)


if __name__ == "__main__":
    sys.exit(main())
