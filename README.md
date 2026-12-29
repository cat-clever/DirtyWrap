# DirtyWrap for Android

> 基于 [HoneyWhiteCloud/DirtyWrap-Android](https://github.com/HoneyWhiteCloud/DirtyWrap-Android) 的可视化 Android 应用：把单文件 root 研究工具 `dw_netd_root_full` 封装成一套深色、玻璃拟态的 Compose UI。**首次提权**通过 Shizuku / Shevery 以 `shell`（uid 2000）身份执行；**获取 Root 之后 App 直接调用本机 `/system/bin/su`**，Root 检测、交互 Root shell、Root 管理、恢复确认与重启都不再依赖 Shizuku / Shevery 或 ADB。
> UI 风格参考 [HmnDev-Tech/shevery](https://github.com/HmnDev-Tech/shevery)。
>
> **本项目仅限自有设备或明确授权的安全研究，风险自担。**

## ⚠️ 危险警告（使用前必读）

- **不要修改 SELinux**：不要执行 `setenforce 0/1`、不要修改 `/sys/fs/selinux` 或 SELinux 策略、不要运行 `restorecon`/刷入策略模块/关闭 SELinux。提权链在部分设备上可能会临时放宽 SELinux 或加载内核模块，这是工具自身行为，**不是让你手动修改 SELinux 的理由**；改错可能导致无法开机或数据损坏。
- **不要动系统关键分区和原厂文件**：不要刷写或重挂载 `boot` / `init_boot` / `vendor` / `system` 分区，不要改 `fstab`、`init.rc`、AVB/dm-verity，也不要手动替换 `/vendor/lib64/...` 等系统库。
- **不要安装来源不明的模块**，不要在 su shell 中尝试 `dd`、`remount`、`restorecon` 或其他危险命令；提权过程中不要强杀进程或中途退出。
- **出现异常直接重启手机**，让内存中的 LKM、页缓存补丁和临时 root 随重启清除，不要反复重试。提权前备份重要数据并保持电量充足；请勿在主力机、银行/支付/工作设备上使用。
- **Root 存活期间不要打开银行、支付或政务类 App**；用完 root 后正常重启，再使用敏感 App。

> 工具会把 SELinux 置为 Permissive（部分设备为临时绕过）并加载第三方内核模块；这些行为均存在导致崩溃、数据丢失或无法开机的风险，请只在可恢复的测试设备上使用。

---

## 功能一览

| 页面 | 内容 |
|---|---|
| **首页 Dashboard** | 渐变极光背景 + 状态 Hero 卡（一个主按钮走完整个流程：连接运行通道 → 一键提权 → 自动确认 Root → 打开 Root shell）、**Root 状态卡**、提权 4 步进度（建立临时通道 → 写入提权组件 → 触发内核提权 → 完成 Root 提权；标准方案不适用时会自动切换备用方案，对应步骤显示「已跳过」）、设备体检 / 恢复系统状态快捷入口、实时日志流 |
| **设备 Device** | 一键体检：内核版本与 DirtyWrap 影响范围判定、KMI 匹配（含启发式推断标注）、**Root 状态实测**、SELinux 状态、`tls`(kTLS) 模块、页大小、关键路径存在性、uid/context；支持刷新 |
| **管理 Manage** | **Root 管理**：临时 Root 生效后，通过 KernelSU / SukiSU-Nova 动态管理器接口为本应用激活管理能力；按应用管理 **Root 授权**与 **隐藏 Root 痕迹**，支持搜索 / 筛选、全局隐藏增强开关、**排除系统应用**（仅列表展示开关，持久化保存）与即时状态显示（详见「Root 管理」一节） |
| **模块 Modules** | **KernelSU 模块与内置 Zygisk 管理**：通过 `/data/adb/ksud` 管理模块与 SukiSU 内置 Zygisk（NyaZygisk），支持内置 Zygisk 状态检测、热启停（`ksud zygisk on/off`）、热重载（`rearm`）、`custom_linker`/`plt_engine` 配置、已服务 Zygisk 模块查看以及与第三方 Zygisk 提供者热切换（`switch`）；常规模块支持列表/搜索/筛选、启停、本地 `.zip` 安装、运行 `action.sh`、内置安全 `WebUI`、卸载/撤销卸载与软重启生效（`soft-reboot`） |
| **控制台 Console** | 终端风格实时输出（按 `[+]`/`[-]`/`[*]` 着色）、顶部「取 Root 引擎」下拉（DirtyWrap 内置 / UHIDRoot / Chillet / LSPrivilege / KernelSU Preload，选择持久化）、按当前状态给出下一步主按钮（一键提权 / 打开 Root shell / 重新检测 / 连接运行通道）、仅在 Root 命令行可输入时显示快捷命令与输入框、复制 / 分享 / 清空 / 停止会话 |
| **设置 Settings** | **应用更新**（检查 GitHub Releases 最新版，支持填写更新软件加速下载地址，默认直连、优先推荐 `https://gh-proxy.com`，下载后有 Root 直接静默安装、无 Root 走系统默认安装）、主题模式（跟随系统 / 暗色 / 亮色）、Material You 动态取色、保持屏幕常亮、高级选项与全部命令、关于（含本应用仓库地址）与安全提示 |

### 设计取向（参考 Shevery）

- Jetpack Compose + Material 3，深色优先（`#070B11` 深空底 + 薄荷绿 `#3DE0A4` / 琥珀 `#F5B544` / 珊瑚 `#FF6B6B` 强调色）
- 自定义 `AppBackdrop`：多层径向渐变极光光晕，亮/暗两套配色
- 玻璃拟态 `DwCard`：半透明 `surface` + 细描边 + 大圆角
- 悬浮胶囊底部导航（选中项填充主色胶囊），边缘到边 `enableEdgeToEdge`
- 等宽字体状态码、圆角终端面板、渐变进度条、底部确认 `ModalBottomSheet`
- **统一的自定义轻提示 `DwSnackbar`**：替换 Material 3 默认的近白色 Snackbar，改为跟随主题配色的圆角卡片 + 状态色描边/图标，按文案自动区分「操作成功（绿）/ 请注意（琥珀）/ 操作未完成（珊瑚红）/ 提示（蓝）」，点击整条或右侧 × 即可关闭
- 所有二次确认（`一键提权`、`恢复系统状态`）统一为带拖拽把手的暗色 `ModalBottomSheet`，不再出现系统白色弹窗

---

## 目录结构

```
direct-temp-root/
├── app/
│   ├── build.gradle.kts                  # Compose + Shizuku + extractNativeLibs/useLegacyPackaging
│   ├── proguard-rules.pro                # 保留 Shizuku 反射目标
│   └── src/main/
│       ├── AndroidManifest.xml           # ShizukuProvider / INTERACT_ACROSS_USERS_FULL 声明
│       ├── jniLibs/arm64-v8a/libdwroot.so  # DirtyWrap 单文件二进制（aarch64 静态 ELF，随 APK 安装到 nativeLibraryDir）
│       ├── java/com/dirtywrap/app/
│       │   ├── MainActivity.kt           # 单 Activity Compose 入口
│       │   ├── DwApplication.kt
│       │   ├── core/
│       │   │   ├── Models.kt             # ExploitAction / SessionPhase / ChainProgress ...
│       │   │   ├── ShellBackend.kt       # ShellBackend / ShizukuBackend / LocalSuBackend（本机 su 直连，失败回退 Shizuku）+ exec 收集器
│       │   │   ├── RootInspector.kt      # Root 检测（优先 App 进程直连 su）
│       │   │   ├── KsuNative.kt / RootManagerModels.kt  # KernelSU 动态管理器 JNI 与数据模型
│       │   │   ├── KsuModuleManager.kt   # KernelSU 模块管理（ksud module list/install/enable/disable/uninstall/action/soft-reboot）
│       │   │   ├── AppUpdater.kt         # GitHub Releases 更新检测、代理加速与 APK 校验下载
│       │   │   ├── PayloadStore.kt       # 校验 nativeLibraryDir/libdwroot.so、管理应用专属日志目录、清理运行残留
│       │   │   ├── DeviceInspector.kt    # 本地 + shell 设备体检
│       │   │   └── KernelCompat.kt       # 内核版本解析、影响范围、KMI 匹配
│       │   ├── vm/MainViewModel.kt       # UiState、Shizuku 监听、会话生命周期、模块管理、应用更新、日志与设置持久化
│       │   └── ui/
│       │       ├── DirtyWrapApp.kt       # 根布局 / 底部导航 / 确认弹层 / 系统安装器与文件选择桥接
│       │       ├── ModuleWebUiActivity.kt # KernelSU 模块 WebUI 承载页与 window.ksu JS 桥
│       │       ├── theme/Theme.kt        # 配色、Typography、DirtyWrapTheme
│       │       ├── components/Common.kt  # AppBackdrop、DwCard、PillButton、MonoText ...
│       │       └── screens/              # Dashboard / Device / RootManager / Modules / Console / Settings
├── .github/workflows/android-release.yml # GitHub Actions：编译 release APK；v* 标签自动发布 Release
├── build.gradle.kts / settings.gradle.kts / gradle.properties
├── LICENSE                               # 本仓库原创 App 代码与文档：GPL-3.0
├── LICENSE-DirtyWrap-Android             # 上游 DirtyWrap 二进制与补丁：GPL-2.0
└── README.md
```

---

## 它是怎么工作的

1. **Shell 通道**：应用合并 manifest 后申请 `moe.shizuku.manager.permission.API_V23`（`ShizukuProvider` 组件另声明 `INTERACT_ACROSS_USERS_FULL`），由已运行的 Shizuku 或 Shevery 提供 binder 服务；授权后反射调用 `Shizuku.newProcess(String[], String[], String)` 以服务进程身份 fork 进程（等价 `adb shell`）。通道身份通过 `Shizuku.getUid()` 实时判定：`2000` 为 shell，`0` 为 root，界面按实际身份显示而不是写死 uid 2000。
2. **内置二进制**：`dw_netd_root_full` 打包为 `jniLibs/arm64-v8a/libdwroot.so`，安装时由系统解压到应用安装目录 `applicationInfo.nativeLibraryDir`（`extractNativeLibs=true` + `jniLibs.useLegacyPackaging=true`，权限 755）。运行前 App 在本地校验 SHA-256 与可执行权限，不再向 `/data/local/tmp` 复制任何二进制；升级/卸载由系统自动替换或删除。
3. **执行**：`cd <nativeLibraryDir> && DW_LOG_DIR=<getExternalFilesDir("logs")> exec <nativeLibraryDir>/libdwroot.so <子命令>`。上游 `src/dw_log.c` 已改为优先读取 `DW_LOG_DIR`，运行日志 `dirtywrap_*.log` 写入应用专属外部目录 `/storage/emulated/0/Android/data/com.dirtywrap.app/files/logs/`，卸载时随应用数据一起清除；未设置 `DW_LOG_DIR` 时保持上游原行为（写到可执行文件同目录）。stderr 逐行、stdout 按块进入控制台（残留片段若以 `# ` / `$ ` 结尾则立即作为提示符输出，无需等待换行）；`pump` 协程同时解析关键字推进进度条。
4. **交互**：`full` 打印 `dropping into root shell ...` 后才启用输入框，可执行 `id`、`getenforce` 等；输入 `exit` 正常退出（进程返回 0 → 会话标记为已退出）。`shell` 子命令进入 netd 域交互 shell（依赖 Stage 0 的 45678 监听）。另有应用内置动作 **`su`（Root 交互 shell）**：不经过 DirtyWrap 二进制；**Root 生效后直接由 App 进程执行 `/system/bin/su`**，无需 Shizuku / ADB，只有本机直连失败且 Shizuku 在线时才回退到原通道。适用于 Stage 1 已成功的设备（包括 Stage 0 不可用的机型）；启动后输入框即可用，`exit` 结束。
5. **停止**：先写入 `exit`，2.5 秒后 `destroy()`，再 1.2 秒仍存活则 `destroyForcibly()`。

### 子命令对照（与原仓库一致）

| 动作 | 命令 | 说明 |
|---|---|---|
| 一键提权 | `full` | Stage 0 + Stage 1，最终进入 `u:r:su:s0` root shell；`full` 受 4K 页大小限制。**仅当服务身份为 shell (uid 2000) 才会进入交互 root shell**；若 Shizuku/Shevery 以 root (uid 0) 运行，上游 `full` 会打印 `already uid 0; skipping stage 0 netd shell` 并跳过 Stage 0，Stage 1 完成后直接返回，应用会在确认弹层和日志中提示这一点 |
| 仅 Stage 0 | `setup` | 覆写 `iptables` → netd 重执行 → 认证 payload 监听 `127.0.0.1:45678`，保存原始字节快照 |
| 仅 Stage 1 | `stage1` | 生成 stage 文件 → crash_dump 桥 → libc++ hook → init → vendor_modprobe 加载 `dfroot.ko` → root（在 24122RKC7C 上为 KernelSU late-load + `su`，SELinux 仍显示 Enforcing；OnePlus 上为 SELinux Permissive） |
| 恢复 | `restore` | 认证关闭监听并写回 iptables 原始字节 |
| 单次命令 | `shell id` | 在 netd 域 root shell 中执行 `id` 并输出 |
| 交互 shell | `shell` | 连接到 netd 域 root shell 进行交互 |
| Root 交互 shell（应用内置） | `su` | **App 进程直连 `/system/bin/su`**（Root 生效后不依赖 Shizuku）；需先在同一开机周期内成功执行 `stage1` 且 App 已获得 su 授权 / 已注册为 Root 管理器。本机直连失败且运行通道在线时自动回退 |

---

## 使用步骤

前置条件（来自上游 README）：

- **aarch64** Android 设备（Android 8.0+，minSdk 26），内核处于 DirtyWrap 受影响范围（v4.20 起，修复点 6.1.195 / 6.6.165 / 6.12.122 / 6.18.68 / 7.3.9 / 7.4-rc6），且已加载 `tls`（kTLS）模块
- 匹配的 GKI KMI（内置 `android12-5.10` … `android17-6.18` 共 9 个 `dfroot.ko` 变体）；**上游仅在 OnePlus CPH2653 / Android 16 / 6.6.144-android15-8 上实机验证**。本项目另外在 Xiaomi 24122RKC7C（HyperOS 4 / Android 17 / 6.6.118-android15-8，KMI `android15-6.6`）上实测 `stage1` 成功拿到 `su` root（见下方「真机实测」）
- 未开启模块签名强制校验（`CONFIG_MODULE_SIG_FORCE` 关闭）
- 开发者选项里 **“日志缓冲区大小”不能为关闭**（否则 libc++ hook 不触发）
- 首次提权前已安装并启动 Shizuku 或 Shevery 服务，且可在系统弹窗 / 应用内授予本应用权限。**需要交互式 root shell 时，首次提权服务必须由 adb / 无线调试以 shell (uid 2000) 启动**；以 root 启动也能跑 Stage 1，但 `full` 不会进入交互会话。**Root 生效后不再需要保持 Shizuku / Shevery 在线**：App 直接调用本机 su。

步骤：

```bash
# 1. 安装 APK
adb install -r dist/DirtyWrap-v1.0.0-debug.apk

# 2. 打开 Shevery / Shizuku 启动服务（按其各自文档，通常为 adb 执行对应启动脚本或无线调试激活）

# 3. 打开 DirtyWrap → 首页主按钮会引导你「连接运行通道」→ 允许权限

# 4. （可选）首页「设备体检」确认内核范围 / KMI / tls / 页大小

# 5. 首页点击「一键提权」→ 阅读底部确认弹层 → 「开始提权」
#    之后全自动：自动尝试可用方案 → 必要时自动切换备用方案 → 自动确认 Root → 自动打开 Root shell
#    出现 root 提示符后输入 id 验证（应显示 uid=0(root) gid=0(root) ... context=u:r:ksu:s0 或 u:r:su:s0）
```

日常只需要首页的一个「一键提权」。`setup` / `stage1` / `restore` / `shell` 等子命令作为高级排障入口保留在「更多 → 高级选项」中。「更多」页不再显示内置二进制 / 日志 / 调试文件卡片。

### 取 Root 引擎切换（2026-12-28 新增）

控制台顶部新增「取 Root 引擎」下拉，`一键提权` 可按所选引擎执行（选择保存在 SharedPreferences 的 `acquire_engine`；会话进行中下拉锁定）：

| 引擎 | 说明 |
|---|---|
| **DirtyWrap 内置**（默认） | 原来的 `full` → 失败自动回退 `stage1` 流程，行为不变。 |
| **UHIDRoot** | 复用 uhidroot 适配：`libdwuhid.so`（原 `tool`）+ 按 `uname -r` 精确匹配 `profiles/index.json` 的配置档 + `late-load.sh`，暂存到 `/data/local/tmp/dw_engine/uhidroot/` 后执行 `./tool --mode=real_cred --force-fire --spray 4096 --spread 4096 300 --profile ./profile.json --workdir /data/local/tmp/dw_engine/uhidroot`（通过 `CVE99491_SHELL_CMD` + `MGR_PKG=com.dirtywrap.app` 调用 `late-load.sh`，脚本内再执行 `ksud late-load --allow-shell --package-name com.dirtywrap.app`，不调用 `monkey`/`am start` 拉起自身）。仅 6.6 / 6.12 / 6.18 内核；开机不足 90s 直接报错、不足 180s 给警告；退出码 0 或 4 视为「步骤完成」（4 = 已拿到 Root 但有 guard/驻留进程/su 未就绪等一般告警），严重 SELinux 异常（`initialized=0` / 策略头恢复失败 / `armed failure` / `late-load` 上下文异常）以退出码 5 失败并提示立即重启，失败/告警时自动回显 `late-load.txt` 尾部。 |
| **Chillet** | 复用 chillets 适配：`libdwchillet.so`（原 `timer`，复制为暂存目录下的 `timer`），按内核 release/release_prefix + page_size 选 conf，优先级为：设备身份匹配的 `dirty/` 机型专用档（rank 0）> 顶层通用档精确 release 命中（rank 1）> 顶层通用档仅 `release_prefix` 命中（rank 2）；**不实现 Samsung 链，samsung_mode=1 的 conf 一律跳过**。只运行 fake 阶段（`--protocol 3 fake` late-load KernelSU，`setsid` 停驻，等 `KSU_LOADED`，超时 480s；fake 阶段在参考实现里由 shell 身份独立启动，不依赖 shell 阶段上下文）：`parking without reap` 只表示停止轮询，停驻后会复查 `KSU_LOADED` / `KSU_STALE` / `KSU_MISSING` 等结果行，仅当命中 `KSU_LOADED` 或 `[ksu] late-load rc=0` 才继续 `su -c id` 校验 `uid=0`（兼容 `u:r:ksu:s0` 与 `u:r:su:s0`），否则按植入失败报错（exit 4）并打印日志尾部；`KSU_MISSING` / `KSU_STALE`（已加载模块 UAPI 不兼容） / `selinux write failed` / `ksud missing` 立即失败（exit 3）并打印日志尾部。`run.sh` 只是监督器（暂存于 `/data/local/tmp/dw_engine/chillet/`，conf 为 `conf/active.conf`），校验通过后置 Permissive（exit 0）；若 KernelSU 已加载但 shell 侧 `su` 不可用（例如开启了 `shell_su_adb_only`），打印日志尾部后以 exit 6 移交 App 侧同时实测本机 `su` 与 shell `su`（`0` / `6` 均进入 App 侧最终 Root 验证）。 |
| **LSPrivilege** | 复用 lspriv 适配：`libdwlspriv.so` + 按 `uname -r` 精确匹配的内置偏移档 `kernel-profiles/<release>.bin`（87 个），暂存到 `/data/local/tmp/dw_engine/lspriv/`，以 `--load-prebuilt-profile <档>` 运行，环境变量 `LSPRIVILEGE_HOME/TMPDIR/LSPRIVILEGE_KSU_LOG/LSPRIVILEGE_MANAGER_PKG/LSPRIVILEGE_KSUD`（管理器 `com.dirtywrap.app`），失败或含 `[!]` 告警时回显 `ksu.log` 尾部到控制台，成功退出码 0。 |
| **KernelSU Preload** | 集成 [woshimaniubi8/CVE-2026-43499-root-KernelSU](https://github.com/woshimaniubi8/CVE-2026-43499-root-KernelSU) 的 KernelSU late-load 预加载器：`preload.so`（上游 `src/preload.c` 以 ksud 桩编译，并为上游 Pixel 9 系列缺失定义的 `opt_disabled_selinux` / `opt_keep_selinux_context` / `opt_patch_self` 提供 weak 默认值 1/0/1，与上游 `src/main.c` 的默认一致；每个产物构建后用 `llvm-readelf --dyn-syms` 校验无非 `@LIB*` 版本化未定义符号，每目标约 128–153KB）按本机 `ro.build.fingerprint`（优先经 Shell 读取 `getprop ro.build.fingerprint`，不可读时回退 `Build.FINGERPRINT`）与 `assets/engines/ksupreload/index.json` 中的真实指纹逐字精确匹配（忽略大小写），**只接受精确指纹命中**；上游指纹为 `unknown` 的参考目标（beryl / rodin）以及上游指纹 build 号与 Pixel 9 相同、疑似模板拼接而无法核实的 duchamp 既不随包也不进入候选，绝不按 `Build.DEVICE` 设备代号或内核版本盲跑（硬编码偏移与具体内核/ROM 绑定，一次失败就可能污染内核状态）。共享 `ksud` 不再单独打包，复用项目统一的 SukiSU-Nova `libdwksud.so`（与 `libdwroot.so` 内嵌者同源，保留管理页 manager/zygisk 子命令与 android17-6.18 模块）：运行前复制为 `/data/local/tmp/dw_engine/ksupreload/ksud`，触发时以 `KSUD_DST` + `KSUD_SKIP_WRITE=1` 复用该文件（preload.so 不内嵌 ksud），`KSUD_LATE_LOAD=1`、`KSUD_ALLOW_SHELL=1`、`KSUD_PACKAGE=com.dirtywrap.app`、SELinux 全局 permissive 同上游默认。**启动前保护**：prepare 阶段先 `id -u` 确认 Shell 通道当前不是 root（读不到/超时 fail-closed 拒绝）；通道已是 uid 0 时直接拒绝启动，避免无意义地触发内核利用；确认界面在通道已是 root 且选中本引擎时禁用「开始提权」。触发前先 `cat /sys/fs/selinux/status` 预热页（仿 UHIDRoot `late-load.sh`，确保 KernelSU `selinux_hide` 能构建 fake status，不会被 `status_page not exist` 永久跳过）。触发命令 `LD_PRELOAD=<preload.so> … /system/bin/toybox id`，**不把 toybox 的 rc 当成功**：合并循环（每轮 1s、最多 30 轮）同时检查 `/proc/modules` 的 `kernelsu` 与 `/system/bin/su -c id` 是否 `uid=0` 且 `u:r:ksu:s0`/`u:r:su:s0`，su 就绪立即成功（`/proc/modules` 不可读不阻塞）；preload 进程自身 rc≠0 且后台 `ksud late-load` 未存活时只给 1 轮宽限即提前失败，不盲等 30s。之后最多等 15s 让后台 `ksud late-load --allow-shell --package-name com.dirtywrap.app` 退出，并在尚未确认 `su` 就绪时补做一次最终 `/proc/modules` 与 `su` 复测，再回显 `ksud.preload.log` 尾部：su 实测通过退出码 0；模块已加载但 shell su 未就绪退出码 6 交 App 侧继续实测；preload 异常退出或 30s 内既无模块、su 实测也未通过退出码 4。`successExitCodes = {0, 6}`。上游另 30 个参考目标（blazer/frankel/mustang/rango/stallion 各 6 版）源码缺少 `PSELECT_WAITER_WORD_SHIFT` 等宏无法编译，上游 README 亦标注为参考、未保证可用，本引擎**不打包不索引**，没有对应指纹的机器会被明确报错拒绝而非盲跑。**同开机尝试护栏**：上游说明失败尝试可能残留污染内核状态、建议重启后再试，故仿 UHIDRoot PARKED 机制在校验暂存文件可读可执行后、命令真正触发前先把当前 `boot_id` 写入 `Android/data/com.dirtywrap.app/files/ksupreload-attempted`（shell 写失败回退 `/data/local/tmp/.dw_ksupreload_attempted`，写不进则以退出码 7 中止而不触发）；`prepare()` 在清理暂存目录前先校验（shell 超时/异常、boot_id 异常、护栏不可读或为空、同 boot 已尝试一律拒绝启动；重启后合法旧 boot_id 自动清除放行）。「恢复系统状态」弹层同样探测该护栏（离线时本地只读外部目录与 `/proc/sys/kernel/random/boot_id`，只接受合法 UUID 与 mtime 判据的旧标记，不误报「系统干净」；命中时提示重启、不提供 restore 按钮）。同 UHIDRoot：优先护栏位于 App 专属外部目录，卸载并同一 boot 内重装会失效；只有写入回退到 `/data/local/tmp` 的副本才跨卸载残留。清理：停止/退出时若 `preload`（toybox）或它拉起的 `ksud late-load` 仍在运行（先以零 fork 内建 `read` 过滤 `/proc/<pid>/comm`（命中 `ll_ksud_inst` 直接视为存活，或 `comm == ksud` 后再读 `cmdline` 并锚定开头匹配 `ksud late-load ... com.dirtywrap.app`，排除当前脚本自身 PID）），不删除 `KSUP_HOME`，避免 `ksud` 安装自身时读 `/proc/self/exe` 变成 `(deleted)` 导致复制失败；只在两者都不存在后 `rm -rf` 本引擎子目录并 `rmdir` 空的 `/data/local/tmp/dw_engine`。产物可由 `tools/build_ksupreload.py` 从上游检出重建（脚本自动跳过 unknown 指纹目标与 duchamp、不再复制独立 ksud，并校验每个产物不存在非 `@LIB*` 未定义符号），上游与随包 `assets/engines/ksupreload/LICENSE` 为 GPL-3.0。 |

非内置引擎的约定：

- 仍然需要 Shizuku / Shevery 的 **shell 通道** 来暂存与启动；引擎二进制与配置档全部随 APK 打包（`assets/engines/<engine>/` 与 `jniLibs/arm64-v8a/libdw*.so`），不联网下载；没有匹配本机内核的配置档时在准备阶段直接报错，不会盲跑。
- **文件位置与卸载残留**：随包数据（引擎二进制、conf、偏移档、late-load.sh、KernelSU Preload 目标库与索引；其 ksud 复用 `jniLibs` 的 `libdwksud.so`）只在 APK 内，卸载即删。四个引擎的暂存统一放共享目录 `/data/local/tmp/dw_engine/<engine>/`（`/data/local/tmp` 属于所有 App 与 shell，卸载 App 不会删除它，也不保证随重启清空）：App 私有数据目录 shell 不可访问/不可执行，`/sdcard` 与 `Android/data` 是 `noexec`；安装目录 `nativeLibraryDir`（`/data/app/.../lib/arm64/`）本身也属于应用安装目录、卸载即删，且 AOSP 默认允许 shell 执行（内置方案就是直接从这里跑 `libdwroot.so`），四个引擎之所以仍先复制 755 到暂存目录，是因为 Chillet 的 `timer`、UHIDRoot 的 `tool`、KernelSU Preload 的 `ksud` 需要自定义文件名，配置档/脚本/日志需要一个可写工作目录，同时规避个别 OEM 对 shell 直接执行 `apk_data_file` 的限制。清理方面：每个引擎命令都注册幂等（`_DW_CLEANED` 防重入）的 `_dw_clean`（复制日志 + 仅清理本引擎自己的子目录并用 `rmdir` 尝试删除空的 `/data/local/tmp/dw_engine`，绝不误删其他引擎保留的目录；若点击「停止」触发 SIGTERM trap 时后台主进程仍存活且未停驻（含 KernelSU Preload 通过 `/proc/<pid>/cmdline` 识别到后台 `ksud late-load` 仍在运行），只做安全落盘护栏/日志与结束 `sleep`/watchdog，不抽走后台进程正在使用的工作目录与运行时脚本，留待下次准备或重启清理），并同时装 EXIT(`trap ... 0`) 与 INT/TERM/HUP 的 trap。四个引擎都是「后台启动二进制（合并 `2>&1`）+ `wait`」：SIGTERM 到达最外层 shell 时 `wait` 会被立即打断、trap 当场执行清理并让监督器以 143 退出（后台引擎进程本身不随之结束）；此前前台同步命令时 shell 要等子进程结束才执行 trap，而 `ShizukuRemoteProcess` 未重写 `destroyForcibly()`（实际只再调一次 `destroy()` 发 `SIGTERM`，并非 `SIGKILL`），会导致停止按钮无法触发 trap 也无法立刻结束外层 shell。每次准备引擎前先执行同一套清理（UHIDRoot / KernelSU Preload 会先完成各自护栏校验再清理；清理旧版 `/data/local/tmp/cve99491` 或暂存目录时仅抢救当前 boot 的 `PARKED`，绝不用旧 boot 覆盖现有护栏，且源 `PARKED` 不可读或抢救失败时保留源目录以维持 fail-closed）；prepare 中途失败（配置档校验失败、写入/复制失败、异常或被取消）会立即回滚清理已写入的半成品；准备成功但进程未启动就被停止或 `open()` 失败时同样兜底清理。运行日志写到 `Android/data/com.dirtywrap.app/files/engine-logs/`（卸载跟随删除）；Chillet 通过实际创建并删除探测文件判断日志目录是否可写，无权限自动退回 `/data/local/tmp` 日志并在退出时删除（可写时该目录下的 `chillet-timer.log` 在停止后保留，下次运行覆盖）；UHIDRoot / LSPrivilege / KernelSU Preload 在退出时尝试把日志复制到该目录，失败则静默丢弃（无残留但会丢排查日志）。**UHIDRoot 的 PARKED 防 panic 护栏**：`libdwuhid.so` 一旦进入 armed 段（或 `park_holder`）就会在 `$workdir/PARKED` 写入当前 `boot_id` 且同一 boot 内不再删除，同一 boot 内即使加 `--force-fire` 也会硬拒绝再次运行（防止二次触发内核 panic）。由于退出清理会删除整个暂存目录，现在在删除前（以及停止/信号 trap 时）先 `mkdir -p` 并持久化到 `Android/data/com.dirtywrap.app/files/uhidroot-parked`，若拿不到外部目录或 `shell` 写入外部目录失败则自动回退写到 `/data/local/tmp/.dw_uhidroot_parked`；若停止时 `tool` 仍在后台运行且尚未写出 `$workdir/PARKED`（`elif` 避免覆盖已复制的 `PARKED`），trap 会写入当前 `boot_id`（读不到时写非空占位符 `unknown`，避免重定向把文件截成空）。`prepare()` 在 UHIDRoot 分支先以单次 shell 命令同时检查外部目录、回退路径、暂存目录与旧版目录中的 `PARKED` 标记（不吞取消异常，超时或执行失败时按 fail-closed 拒绝启动），只要命中当前 `boot_id`（或读不到 `boot_id`/标记不可读/空文件/非合法 UUID）就直接报错拒绝；重启后合法旧 `boot_id` 自动放行并清理，而跨重启残留的 `unknown`/空/截断标记在 mtime 明确早于本次开机时间（`now - /proc/uptime - 10s`）时也会自动清理解锁，不会永久锁死。「恢复系统状态」弹层同样会探测该 `PARKED` 护栏（离线时也可通过外部目录探测并给出手动重启指引）。注意优先路径位于 App 专属外部目录，卸载 App 会一并删除（若卸载后同一 boot 内重装，护栏会失效；只有回退到 `/data/local/tmp/.dw_uhidroot_parked` 的副本才会跨卸载残留并在下次开机准备时自动清理）。**已知边界**：① EXIT trap 只在正常退出/显式 `exit` 时触发，INT/TERM/HUP trap 也只在信号送到最外层 shell 进程本身时才执行；`SIGKILL`、断线后 shell 已死、App 被强杀或在引擎会话中途卸载 App 时 trap 没机会跑，暂存与硬编码临时文件不会自动消失，要等下一次启动/准备引擎时清掉（或手动 `rm -rf /data/local/tmp/dw_engine` 并删除上面列出的硬编码文件）；trap 也不会结束 `setsid` 停驻或仍在后台运行的 `timer`/`tool` 子进程（设计如此），它们在清理之后才写出的硬编码临时文件仍可能成为新残留；② 「超时」清理只存在于 Chillet 监督器内部的等待循环（fake 阶段 480s，超时 exit 5 会触发 trap）；UHIDRoot 与 LSPrivilege 的等待没有超时上限，点「停止」时进程发 `SIGTERM` 打断 `wait` 立即触发 trap 清理；③ 引擎常驻的 timer / tool 进程不受卸载影响，卸载 App 不会结束它们——这是这些提权方式本身的性质；④ 内置 DirtyWrap 方案自己的 `/data/local/tmp/dwroot` 运行目录不受本次改动影响（见下文「运行期目录」）。
- **不做引擎间自动回退**：引擎失败（非 0 退出码、准备失败）时流程标记为「提权未完成」，日志与 toast 提示可切换其他引擎或改回内置方案重试；只有「内置」引擎仍是 Stage 0 → Stage 1 自动回退。
- 引擎退出码被接受后会复用原有的一键收尾：`su -c` 实测 Root → 成功则自动打开 Root shell（`ROOT_SU`，直接由 App 调 `/system/bin/su`）。
- 「停止」只会向外层监督 shell 发 SIGTERM 并结束它（引擎二进制以后台+`wait` 运行，不随监督器结束；trap 立即执行暂存清理），1.2s 后仍在则再调一次 `destroyForcibly()`（在 `ShizukuRemoteProcess` 上等价于再次 `destroy()`）；引擎自己停驻的内核线程/进程（chillet timer、uhidroot tool）不会也不应被连带杀掉，需要清理请重启手机。

### 一键提权自动流程（2026-12-25 更新）

**问：一键提权时，如果 Stage 0 不行，会自动尝试 Stage 1 吗？**（仅「DirtyWrap 内置」引擎；其他引擎见上一节，不自动回退）

**答：会。** 新版 `MainViewModel` 的自动流程如下：

1. 点击「一键提权」后运行 `full`（等价上游 `setup` + `stage1`）。
2. 若 `full` 因 Stage 0 失败而异常退出（识别日志关键字 `stage 0` + `fail` / `not come up` / `timed out` 等；或者失败时 Stage 0 未建立、Stage 1 尚未开始），且**不是用户主动停止**、Shell 通道仍就绪，App 会自动清理上一次会话状态并直接启动备用方案 `stage1`，进度卡第 1 步显示「已跳过」，不需要用户再次点击。
3. `stage1` 成功后 App 会自动执行 Root 状态检测（`su -c` 读取 `id`/`getenforce`），确认拿到 Root 后自动打开 Root shell（`exec /system/bin/su`），输入框立即可用，首页显示「Root 会话已激活」。
4. 若备用方案仍失败，或 Root 检测未通过，流程标记为「提权未完成」，日志给出可操作的建议（保持解锁后重试、查看控制台日志），不会误报成功。
5. 如果运行通道本身已是 root（uid 0），`full` 会跳过 Stage 0；App 同样会在确认 Root 后自动打开 Root shell。如果当前已经检测到 Root 可用，点「一键提权」或「打开 Root shell」会直接进入 Root shell，不再重复提权。
6. 用户点击「停止」会立即终止，不会触发自动回退。

**界面友好化**：

- 首页不再摆放 `full` / `setup` / `stage1` / `su` 等命令式入口，只有一个主按钮「一键提权」；按钮会随状态变为「连接运行通道」/「查看进度与日志」/「打开 Root shell」/「打开交互控制台」。
- 提权进度改为中文 4 步（建立临时通道 → 写入提权组件 → 触发内核提权 → 完成 Root 提权），自动切换备用方案时第一步标注「已跳过」。
- 提权进度与 Root 实测结果保持一致：只要 Root 状态卡确认已获取 Root（哪怕 App 被系统回收后重新打开，或 Root 是本机原本就有的），进度卡就会把有效步骤全部标为完成并显示 `已完成/总步骤`（备用方案下为 `3/3 步完成`，标准方案下为 `4/4 步完成`），不会再停在 `0/4`。
- 进度同时按本次开机持久化（`chain_state` + `stage0_skipped` + `/proc/sys/kernel/random/boot_id`）：App 进程被回收或从最近任务划掉后重开，仍能还原「已跳过第 1 步 / 已完成步骤」；重启手机后 `boot_id` 变化，旧进度自动作废，回到未提权状态。
- 确认弹层、控制台、Root 状态卡文案全部改为面向普通用户的说明；失败文案不再只显示 `exit=1`，而是给出下一步该怎么做；`setup`/`stage1` 手动入口只保留在「更多 → 高级选项」。

### Root 状态检测

- **判定方式**：**优先由 App 进程直接执行本机 `/system/bin/su -c`**，读取真实返回的 `id` 与 `getenforce`；只有 `exit 0` 且 `uid=0(root)` 才判定为「已获取 root」。本机直连失败且 Shizuku / Shevery 在线时，自动回退经 shell 通道（uid 2000）执行同一检测。检测只读，不修改系统状态。
- **展示内容**：已获取时显示 `uid=0(root) ... context=u:r:ksu:s0`、`su 可用`、`SELinux Enforcing/Permissive`、`/system/bin/su` 与实测时间；未获取时显示原因（如 su 不存在 / 超时 / 未返回 uid=0）和提权引导。
- **自动检测时机**：应用启动、Shizuku 通道连接或授权成功、回到前台、设备体检、以及 `stage1` / `full` / Root shell 会话结束后；每次自动/手动检测都会重新执行 su，不复用旧结果。**Shizuku 不在线时，应用启动 / 回到前台仍会用本机 su 完成检测**；首页与「设备」页的 Shell 通道卡在此时显示「Root 直连 / Root 已生效」，不再催促连接。
- **手动检测**：点首页或「设备」页的 Root 状态卡片（「重新检测」），结果写入「控制台」日志并弹出 toast；自动检测由「未获取 → 已获取」时也会追加一条 `[Root 检测]` 日志。
- 检测结果反映的是**当前内核内存态**：重启后 `su` 消失，卡片会回到「未获取 Root」，重新点首页「一键提权」即可（会自动跳过不适用的步骤）。

### 本地文件与卸载说明（2026-12-25 晚更新）

- **「更多」页已移除内置二进制 / 运行日志 / 调试文件卡片**（不再显示路径、校验、日志列表、本地残留清理入口）；`MoreScreen` 仅保留外观、高级子命令与关于。
- 二进制仍打包在 `lib/arm64-v8a/libdwroot.so`（`applicationInfo.nativeLibraryDir`，系统解压），运行日志仍通过 `DW_LOG_DIR` 写到应用专属目录 `/storage/emulated/0/Android/data/com.dirtywrap.app/files/logs/`；卸载 App 时两者随系统自动删除。
- 上游运行期目录 `/data/local/tmp/dwroot/` 仍由二进制自身使用（`bootstrap`、`ksud`、iptables 快照等，约 10 MB）；旧版 `/data/local/tmp/dwroot_app/` 不再写入。需要彻底清理时可直接用 root 执行 `rm -rf /data/local/tmp/dwroot_app /data/local/tmp/dwroot`，但删除快照后将无法再执行标准方案 `restore`，仍依赖快照时请先恢复或直接重启。
- **上游源码改动（日志目录可重定向）**：`src/dw_log.c` 的 `dw_log_init` 优先读取 `DW_LOG_DIR`，未设置时回退；当前 `libdwroot.so` 用 NDK r28c 重建并包含 `patches/dwroot-shell-fixes.patch` 与 `patches/dwlog-env-dir.patch`。复现：`git apply patches/dwroot-shell-fixes.patch patches/dwlog-env-dir.patch` 后执行 `NDK=<ndk路径> ALLOW_PREBUILT_KO=1 bash build/build.sh`，把 `files/dw_netd_root_full` 复制为 `app/src/main/jniLibs/arm64-v8a/libdwroot.so`。

### 恢复

首页快捷入口和「更多 → 高级选项 → 恢复系统状态」都走**智能恢复确认**：点击后先实测 Root 状态并检查标准方案的临时通道、iptables 快照与运行目录，再按结果给出不同文案和按钮（弹层显示检测中 → 检测完成自动切换，检测失败可重新检测）：

| 检测结果 | 弹层提示 | 可用操作 |
|---|---|---|
| 检测中 | 正在实测 Root 与临时文件 | 取消 |
| Root 仍有效（无论标准方案是否有残留） | **需要重启手机才能完全恢复**：Root 加载在内核内存，`restore` 只能还原标准方案通道，不能清 Root/su，也不能把 SELinux 切回 Enforcing | **恢复并重启手机**（主按钮，Root 生效时直接经本机 su 重启，无需 Shizuku）、仅执行 `restore`（仅 Shizuku 在线时提供）、取消；无 Shizuku 时显示「可直接重启手机彻底恢复，无需先执行 restore」 |
| 无 Root，但标准方案运行目录仍有残留 | **可以直接恢复，无需重启**：先尝试 restore 关闭临时通道并还原 iptables 快照；若提示没有有效快照或失败，直接重启即可彻底恢复 | 执行 `restore`、或直接重启手机、取消 |
| 无 Root 且无残留 | 系统已是干净状态，不需要 restore 或重启 | 知道了；仍要重启手机 |
| 无 Root 且无 Shizuku / 本机 su 可用（无法检测）或检测超时 | 暂时无法确认，不提供恢复或重启按钮，避免误操作 | 重新检测、取消 |

- **Root shell 打开时也可用**：首次提权成功后 App 会自动打开 Root shell，此时「恢复系统状态」不再置灰。首页快捷入口和「更多 → 高级选项 → 恢复系统状态」都可正常点击并完成检测；只有提权/攻击链会话仍在运行、部署文件处理中或正在重启时才会禁用。
- **重启二次确认**：在恢复弹层里点击「恢复并重启手机」「或直接重启手机」或「仍要重启手机」后，**不会立刻重启**，而是先切换到确认页「确认重启手机？」，说明会丢失未保存内容、关闭 Root shell、Root 与 su 在重启后失效；只有再点「确认重启」才会发出重启请求，点「先不重启」返回上一页。确认后弹层变为「正在请求重启…」，**Root 生效时优先由 App 进程直连本机 su 执行 `svc power reboot` / `reboot`**，本机 su 不可用且 Shizuku 在线时才回退 `su -c reboot` 等通道命令；成功会追加日志并提示开机后重新提权；全部命令失败则提示长按电源键手动重启。发出请求后手机会在几秒内重启，未保存的内容可能丢失。
- **弹层只展开一次**：恢复弹层的内容区固定高度（随屏高在 440–520dp 间取值，内容超出时内部滚动）；从「正在检查系统状态…」切换到检测结果或重启确认页时只替换内容，不再因高度变化触发第二次展开动画。
- **仅执行 restore**：只运行 `restore`（关闭认证监听并写回 iptables 原始字节），不会卸载 Root，也不会清除 `/system/bin/su`；该动作仍需 Shizuku / Shevery 运行通道（Root 生效后可用本地 su 重启彻底恢复，无需它）。弹层关闭后切换到控制台查看日志，完成后自动刷新本地部署状态。如果当前正打开着 Root shell，App 会先温和地发送 `exit` 关闭它，等会话结束后再以独立进程执行 `restore`。
- **手动重启**：重启即可还原页缓存补丁、LKM 与 SELinux 状态（回到 Enforcing）；重启后 Root 失效，可在首页重新一键提权。
- ⚠️ **切勿在 `u:r:su:s0` shell 中执行 `setenforce 1`**：su 域在策略中没有 allow 规则，切回 Enforcing 会立即杀死该 shell。请用上面的「恢复并重启手机」或长按电源键重启。

### Root 管理（2026-12-25 新增）

本应用使用 DirtyWrap 取得的是 **KernelSU / SukiSU-Nova 的临时 Root**（`su` 通过 `ksud late-load` 加载到本次开机的内核内存中），因此可以直接复用 KernelSU 的应用授权与隐藏机制，而不需要另装管理器：

- **激活管理接口**：临时 Root 生效后打开底部 **管理** 页。首次使用点「激活 Root 管理」——App 会通过 `execSu`（优先 App 进程直连本机 su，只有直连失败且 Shizuku 在线时才回退）调用 `/data/adb/ksud manager add <本应用包名> <证书DER长度> <签名证书SHA-256>` 与 `set-enabled true`，把本应用注册为内核认可的 **dynamic manager**；随后按提示点「重启应用并激活」。点击后 App 由本机 su 起一个 `setsid` 脱离会话的延迟子进程，约 1.8 秒后执行 `am start` 自动重新打开本应用（只重启 App 进程，不会结束 Root，也不会重启手机）；之所以不用 `AlarmManager`，是因为 Android 12+ 会以 `BAL_BLOCK` 拦截后台 `PendingIntent` 启动 Activity。重新启动的 App 进程会被内核在 `setresuid` 时自动安装 `anon_inode:[ksu_driver]` fd，管理页自动回到「管理」Tab 并显示「管理接口已连接」与内核版本。已注册的进程以后打开 App 会直接进入已激活状态；**Shizuku 断开后该页仍可正常加载、筛选和修改配置**。
- **排除系统应用**：管理页顶部新增开关卡（副文案「仅在列表中隐藏系统应用，不改变授权与隐藏配置」）。开启后应用列表、搜索、统计（已选 / 全部 / 已授权 / 已隐藏）与「可管理」计数只统计非系统应用，并提示「已从列表隐藏 N 个系统应用」；关闭立即恢复显示。该开关只影响本地列表展示，不撤销任何已有授权或隐藏配置，选择持久化到 SharedPreferences（`root_exclude_system`），重启 App 后保留。
- **完整应用清单**：`AndroidManifest.xml` 声明了 `android.permission.QUERY_ALL_PACKAGES`（仅用于 Root 管理页列出设备已安装应用），避免 Android 11+ 包可见性过滤导致列表只返回少量应用。本机共有 609 个已安装包，过滤掉 `uid < 10000` 的系统共享 UID 包（如 `android`、`system`、`com.android.phone` 等，无法按应用安全写入 KernelSU profile）与 App 自身后，可管理应用为 531 个；微信等三方应用与普通系统应用均可被搜索并管理。系统共享 UID 包仍不会显示，因为它们与系统核心服务共用 UID，授权或隐藏会波及整个 UID。
- **Root 授权**：在应用列表（支持按名称 / 包名搜索，按「全部 / 已授权 / 已隐藏」筛选；已配置的应用排在前面）里打开某个应用的「Root 授权」开关，即向内核写入 `allow_su=true` 的默认 root profile。该应用下次启动后即可调用 `su` 申请 Root；关闭开关会撤销授权。
- **隐藏 Root 痕迹**：对未获 Root 授权的应用打开「隐藏痕迹」开关；App 会写入 `allow_su=false, umount_modules=true` 的非 root profile，使该应用进程看不到 KernelSU / 模块的挂载，**并在需要时自动尝试打开全部受支持的全局隐藏增强**。该应用需重新打开后生效。已获 Root 授权的应用不能同时隐藏——请先关闭它的 Root 授权。
- **全局隐藏增强**：管理页的「隐藏增强」卡片显示当前内核支持并启用的全局特性开关（对全部进程生效）：`KERNEL_UMOUNT(1)` 对隐藏应用卸载模块挂载、`MOUNT_HIDE(16)` 过滤 `/proc/mounts` 中的 KSU 挂载标记、`SELINUX_HIDE(4)` 伪装 SELinux 状态与策略读取、`AVC_SPOOF(10003)` 对检测应用伪造 SELinux AVC 拒绝日志。
- **作用域与边界**：授权、隐藏均立即写入内核内存，只对当前这次开机生效；重启后消失，需要重新提权再设置。隐藏基于 KernelSU / SukiSU-Nova 内核特性，**不能保证绕过所有检测工具**（例如对挂载 / 进程 / 系统调用痕迹同时做交叉校验的检测应用）；设备内核不支持的特性不会出现在列表中。激活所需的本机签名证书由 App 在运行时从自己的 `PackageInfo` 读取，不写死在代码里。
- **关闭隐藏 / 还原**：关闭某应用的「隐藏痕迹」写回 `umount_modules=false`；如需同时关掉全局增强，可在「隐藏增强」卡片中逐项关闭。重启设备则所有临时改动一并失效。
- **实现文件**：`tools/native/dwksu.c`（JNI + CLI 共用的 UAPI 调用实现，编译为 `app/src/main/jniLibs/arm64-v8a/libdwksu.so`）、`core/KsuNative.kt`、`core/RootManagerModels.kt`、`ui/screens/RootManagerScreen.kt`、`MainViewModel.kt` 中的 `refreshRootManager / activateRootManager / toggleRootGrant / toggleRootHide / toggleRootFeature / restartAppForKsu`。JNI 通过扫描 `/proc/self/fd` 找到 `ksu_driver` 匿名 inode，不依赖任何额外库。
- **重新编译 JNI**（NDK r28c）：`$NDK/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android26-clang -O2 -shared -fPIC -o app/src/main/jniLibs/arm64-v8a/libdwksu.so tools/native/dwksu.c`。同一源码加 `-DDWKSU_CLI -fPIE -pie` 可编出命令行诊断工具（`dwksu probe` 的 `rc` / `fd` / 版本与 feature 状态）。

### Stage 0 排错（`setup` 报 `listener did not come up`）

日志对照（上游 `cmd_setup`，[dw_netd_root_full.c](https://github.com/HoneyWhiteCloud/DirtyWrap-Android)）：

1. 打印 `writing embedded payload (N bytes) ...` 后**没有** `[-] dw_write failed` / `DirtyWrap race write/verify failed` → kTLS 页缓存写入已经发生并通过 `pread` 回读校验，写原语没失败。
2. 之后是 16 轮（每轮 0.7 s，共约 11 s）`svc wifi disable/enable`、`cmd connectivity airplane-mode enable/disable` 触发 netd 重新 fork+exec `iptables-restore`，每轮向 `127.0.0.1:45678` 发认证 `P` 探活。
3. 全部失败才打印 `[-] listener did not come up (try again)`，退出码 1。说明问题在 **「netd 重新 exec 被补丁的 iptables」这一步**，或载荷进 netd 后没起来；不是 App、Shizuku 通道或 DirtyWrap 写原语的问题。`route=unknown` 只是 shell 读不到 `/proc/kallsyms`（影响 Stage 1 的路线提示），与 Stage 0 无关。

用 `tools/stage0_diag.sh` 在设备上收集证据（`adb` 或 Shizuku shell，uid 2000 即可）：

```bash
adb push tools/stage0_diag.sh /data/local/tmp/stage0_diag.sh
adb shell sh /data/local/tmp/stage0_diag.sh                 # 只读：文件 inode / symlink、tls 模块、dwroot、补丁页字节、45678、进程、avc
adb shell sh /data/local/tmp/stage0_diag.sh --trigger       # 逐条复现 4 条触发命令并打印 rc 与 wifi_on / airplane_mode_on 是否真的翻转
adb shell sh /data/local/tmp/stage0_diag.sh --exec-test     # 以 shell 身份执行一次 /system/bin/iptables -L（测完必须重启）
```

判读：

- **第 4 节**：`0x28000` 处前 16 字节应等于 `iptables.auth`，后跟 `02 00 b2 6e 7f 00 00 01`（`127.0.0.1:45678` 的 sockaddr）→ 页缓存补丁在当前开机周期内仍在；若已是原始指令字节说明已重启/被回收，需重新跑 `setup` 再测。
- **第 1 节**：`/system/bin/iptables` 与 `/system/bin/iptables-restore` 的 inode 必须相同（同一 multicall 二进制的 symlink）；若 netd 实际 exec 的是另一个 inode，补丁不会生效。
- **`--trigger`**：若某条命令 `rc≠0` 或 `wifi_on` / `airplane_mode_on` 没变，说明该 ROM 拒绝了 shell 的开关命令（`setup` 内部把输出丢进了 `/dev/null`，看不到报错）；若开关正常翻转但 45678 始终没监听，说明该 ROM 的 netd 在 WiFi/飞行模式切换时不再重新 exec `iptables-restore`（Android 17 / HyperOS 改动），需要换触发方式。
- **`--exec-test`**：若 45678 出现监听，说明补丁页对 exec 生效、载荷本身能在 shell 域起来 → 问题锁定在 netd 触发或 netd 域策略（看第 6 节有没有 `avc: denied { name_bind } ... netd`）；若仍无监听 → 载荷执行即失败，或 exec 没落在被补丁的 inode。此测试留下的监听进程是 **shell 身份**（`setuid(0)` 会失败），不能替代 `setup`，测试后重启清除，再重新 `setup`。
- **`--exec-test` 测完到下次重启前不要跑 `setup`**：残留的 shell 身份监听会通过 `P` 探活，让 `setup` 误报成功、随后 `stage1` 以 uid 2000 失败。

---

## 构建

环境：JDK 17、Android SDK Platform 35 + Build-Tools 35.0.0、Gradle 8.7（wrapper 已配置）、AGP 8.6.1、Kotlin 2.2.10、Compose BOM 2025.06.01。

```bash
# 任何 JDK 17 均可；下面是本机曾使用的示例，可按实际环境调整
export JAVA_HOME="${JAVA_HOME:-$HOME/.gradle/jdks/eclipse_adoptium-17-aarch64-os_x.2/jdk-17.0.20.1+1/Contents/Home}"
export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"

./gradlew :app:assembleDebug    # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease  # app/build/outputs/apk/release/app-release.apk
```

说明：

- 根 `build.gradle.kts` 使用 **AGP 8.6.1**：`androidx.core:core-ktx:1.16.0` 与 `lifecycle 2.9.1` 要求 AGP ≥ 8.6，而本机 Gradle wrapper 为 8.7（AGP 8.7.x 需要 Gradle 8.9）。
- `.github/workflows/android-release.yml` 会在 push 到 `main`、PR 或手动触发时运行 `./gradlew clean :app:assembleRelease`，把 APK 作为 Actions artifact 上传；推送 `v*` 标签时会自动创建 GitHub Release 并附加 `DirtyWrap-release.apk`。
- release 目前复用 debug 签名且 `isMinifyEnabled = false`，方便 `adb install` 与侧载测试；它不是生产签名，正式分发请换成自己的 keystore。
- 已在本机 24122RKC7C 真机上通过 `adb shell`（uid 2000）执行 `stage1` 实测：`/system/bin/su -c id` 返回 `uid=0(root) ... context=u:r:ksu:s0`，进程退出码 0，清理后页缓存恢复、重启后 root 消失。`full` 因该机 Stage 0 无法触发 netd 重执行而不可用（不是 App 问题）。

---

## 已知限制

- Shizuku `newProcess` 在 SDK 13.1.5 中是 `private`（demo 通过反射），这里同样用反射调用，并用 `proguard-rules.pro` 保留；若未来 Shizuku API 移除该私有方法需改为直接 `IShizukuService` binder 调用。
- 进度条的阶段推进依赖 stdout/stderr 关键字匹配，日志格式变化时需要同步调整 `MainViewModel.handleProcessLine`。
- 交互提示符即时显示基于启发式判断（stdout 残留片段以 `# ` / `$ ` 结尾），若内部 shell 的提示符风格不同，可能仍要等到下一次换行才出现；输出内容本身不会丢失。
- `Shizuku.getUid()` 读取失败时身份显示为「Shizuku 服务进程」，不影响执行；`full` 以 root 服务运行时不会进入交互会话，这是上游行为，不是应用故障。
- `full` / `stage1` 要求 4K 内核页；16K 页设备会直接报错返回。
- 内置二进制 `jniLibs/arm64-v8a/libdwroot.so` 由上游源码用 NDK r28c 重新编译，包含 `patches/dwroot-shell-fixes.patch`（针对 6.6.118 的 16 字节 bridge 写入与清理挂起问题）与 `patches/dwlog-env-dir.patch`（支持 `DW_LOG_DIR` 重定向日志目录），遵循 GPL-2.0；原始上游源码与编译说明见补丁文件及「真机实测」一节。

---

## 代码审查与修复记录（2026-12-25）

对照上游源码 [dw_netd_root_full.c](https://github.com/HoneyWhiteCloud/DirtyWrap-Android) 与 Shizuku API 13.1.5 字节码做了逐项核对，发现并修复：

1. **过早判定进入 root shell（逻辑 bug，已修）**：`handleProcessLine` 原先把 `full chain complete` 也当作进入 root shell 的标志。上游在实际连接 `127.0.0.1:45678`、发送 boot 命令之前就会打印该行；若随后连接失败，或服务以 root (uid 0) 运行（打印后直接退出 0），界面会误以为已进入交互会话——输入框被提前启用，且正常结束被误标成「会话已退出 (STOPPED)」。现改为只认 `dropping into root shell`，root 服务场景走正常 `SUCCESS`，并在确认弹层与日志中说明「会跳过 Stage 0、非交互结束」。
2. **停止与启动的竞态（已修）**：`stopSession()` 在 `process == null` 时只取消协程；如果当时 `runExploit` 恰好刚完成 `open()` 拿到远程进程，进程可能漏杀。现在 `runExploit` 在拿到进程后补查 `stopRequested` 并销毁进程，`stopSession` 也补一次延迟清理。
3. **交互提示符不及时显示（体验问题，已修）**：`full` 交给 root shell 后，输出由二进制原样 `fwrite` 到 stdout，提示符 `:/ # ` 没有换行，原来的 `readLine()` 会一直缓存到用户发出下一条命令。现改为按块读取并按换行切分，残留片段匹配提示符（忽略 ANSI 转义）时立即输出。
4. **身份文案写死 uid 2000（准确性问题，已修）**：Dashboard / Device / More / 确认弹层改为读取 `Shizuku.getUid()` 显示真实身份，并在 root 服务时给出提示。
5. **杂项（已修）**：`restore` 不再被当作 Stage 0 去推进进度；`full` 以 root 服务完成时不再把未执行的 Stage 0 标成已完成；第 4 步标题改为「Permissive / Root」。

核对无误的点：Shizuku API 13.1.5 的 `ShizukuRemoteProcess.waitForTimeout(long, TimeUnit)` / `alive()` 确实存在，`waitFor()`/`exitValue()` 的异常包装与兼容层匹配；`process.outputStream` 的 13 MB 流式写入与 `waitForCompat` 配对正确；字节十六进制格式化 `%02x` 对 `Byte` 不会符号扩展（0x8f → `8f`）；二进制 `full`/`stage1`/`setup` 的实际输出字符串与关键字表匹配；合并后的 manifest 已包含 Shizuku 权限声明；`lintDebug` 为 0 errors（8 条 warning 均为依赖版本提示、资产二进制提示与 lint 自身 issue registry 版本提示）。

---

## 真机实测：24122RKC7C（HyperOS 4 / Android 17 / 6.6.118-android15-8 / android15-6.6）

### 最新一轮实测（2026-12-25 15:53–15:57，脱离 Shizuku）

构建 `./gradlew clean :app:assembleDebug --no-daemon --console=plain` 成功（13s），APK 安装覆盖旧版后验证：

- **Root 生效并主动停掉 Shizuku / Shevery**（`am force-stop com.hamondev.shevery` + `killall shizuku_server`，`ps` 确认 `libshizuku.so`、`shizuku_server`、`com.hamondev.shevery` 均不存在，临时 Root 仍在）：
  - 强杀并重开 App 后，首页自动显示「ROOT 已就绪 · 本机 su / Root 权限已就绪」「Root 直连 · Root 已生效 · App 直连本机 su · 已脱离 Shizuku / ADB」，Root 状态卡显示 `uid=0(root) ... context=u:r:ksu:s0`、`su 可用`、`实测于 15:54:40`；无任何「请连接运行通道」提示。
  - 点「打开 Root shell」成功启动会话（日志 `▶ 开始执行 su`），在交互输入框执行 `id`，控制台回显 `uid=0(root) gid=0(root) groups=0(root) context=u:r:ksu:s0`，全程无 Shizuku 进程。
  - 恢复弹层自动完成检测，显示「检测到 Root 权限仍然有效 / 需要重启手机才能完全恢复」；**不再提供「仅执行 restore，不重启」**，提示「Shizuku / Shevery 未连接：可直接重启手机彻底恢复，无需先执行 restore。」，底部仅「取消」「恢复并重启手机」；点后者可进入二次确认页（已点「先不重启」退出，未实际重启）。
  - 管理页仍显示「管理接口已连接 · KernelSU 3.0.0 · uapi 6」并可正常刷新应用列表（说明已注册管理器的进程不再依赖 Shizuku）。
- **「更多」页**：只剩外观、`SUBCOMMANDS`（一键提权 / setup / stage1 / 恢复 / 检测临时通道权限）等卡片；原先的本地文件 / 内置二进制 / 运行日志 / 清理残留入口均已不存在。
- **排除系统应用（包可见性修复前）**：在管理页打开开关后，统计从「已选 226 / 226、可管理 226」变为「已选 3 / 3、可管理 3」，并显示「已从列表隐藏 223 个系统应用」；`run-as` 读取 `shared_prefs/dirtywrap_prefs.xml` 确认 `root_exclude_system=true`；强杀重开 App 后仍保持 3 / 3，说明持久化生效。此开关仅影响列表，未改动授权或隐藏配置。
- 验证过程中为测试“未注册管理器”场景曾临时执行 `ksud manager remove`，该操作会同时撤销 App 管理器的隐式 su 权限，Home 正确显示未获取 Root；随后已用 `ksud manager add com.dirtywrap.app 744 32a39a6291fc775ed29d82a5896f67a119960936c92747291e30c7abbf7157e5` 与 `set-enabled true` 恢复注册并复测管理页正常。日常使用不要手动 remove。
- **首次提权仍需要 Shizuku / Shevery**（此时 App 还没有 Root）；获取 Root 并注册为动态管理器后，App 才获得直连本机 su 的能力，此后 Shizuku / ADB 断开不影响 Root 检测、Root shell、管理页与重启。

### 管理列表全量应用修复实测（2026-12-25 16:05）

现象：Root 管理页原先只列出 226 个应用，搜索不到微信。原因不是 KernelSU allowlist，而是 Android 11+ 的包可见性机制——旧 `AndroidManifest.xml` 只声明了 Shevery / Shizuku 的 `<queries>`，`PackageManager.getInstalledApplications(0)` 只能看到系统放开的部分包。

- 修复：在 `app/src/main/AndroidManifest.xml` 增加 `<uses-permission android:name="android.permission.QUERY_ALL_PACKAGES" />`（普通安装权限，无需运行时弹窗）；重新执行 `clean :app:assembleDebug` 成功并覆盖安装到 24122RKC7C。
- 修复后管理页显示「已选 531 / 531、可管理 531」。设备 `pm list packages` 实际共 609 个包（三方 245、系统 364，另含 XSpace 999 用户空间）；差额为 `uid < 10000` 的系统共享 UID 包及本 App 自身，属于不可/无需单独配置的限制。
- 在搜索框输入包名 `com.tencent.mm` 后显示「已选 1 / 531」，列表条目为「微信 · com.tencent.mm · 允许 Root · 隐藏痕迹」（微信 8.0.80，安装路径 `/data/app/...`，不带 `FLAG_SYSTEM`）。
- 重新测试「排除系统应用」：开启后变为「已选 243 / 243」，并提示「已从列表隐藏 288 个系统应用」；强杀重开 App 后 `root_exclude_system=true` 仍生效。验证后已把开关恢复为关闭（`root_exclude_system=false`、531 / 531），方便直接查看完整列表。
- 本次产物：`dist/DirtyWrap-v1.0.0-debug.apk`，25,392,961 字节，SHA-256 `1833cde3817fedbe3c2adbc10f6f66ec336a9babfa647539260ceed1962921af`。

**结论：`stage1` 可提权成功，但上游原版二进制在本机会失败在两个新问题上；本项目已修复并重新编译资产。**

实测事实：

- `setup`（Stage 0）在本机走不通：`svc wifi` / `cmd connectivity airplane-mode` 不会让 netd 重新 fork `iptables-restore`（两个 worker 自开机存活 6 天多，PID 不变），shell 无权限杀 uid 0 的 worker；这是 ROM/netd 行为差异，不是 App 或写原语的问题。
- `stage1` 走通了整条 DWRoot 链：kTLS DirtyWrap 写原语 → `crash_dump64 ← splicehelper` → `/vendor/lib64/libstagefright_aidl_bufferpool2.so ← dfroot.ko`（KMI `android15-6.6`）→ `libc++.so` shellcode + trampoline → init hook → `dfroot.ko` → `bootstrap` → `ksud late-load OK` → `/system/bin/su` 出现。
- 成功态为 **SELinux 仍 Enforcing、root 通过 KernelSU `su` 获得**：`adb shell` 执行 `/system/bin/su -c 'id'` → `uid=0(root) gid=0(root) groups=0(root) context=u:r:ksu:s0`。上游预期的 “SELinux Permissive” 在本机没有出现，`/sys/fs/selinux/enforce` 仍为 1（上游 `verify` 原本因此返回 5，已改为识别 `su`）。

对上游二进制的两处修复（见 `patches/dwroot-shell-fixes.patch`，用 NDK r28c 重新编译）：

1. **crash_dump64 bridge 大块写入只落下前 16 字节**：`patch_file_dw(..., use_helper=1)` 以 4096 字节写 vendor `.so` 时，回读发现只有 payload 前 16 字节进了页缓存，其余仍是原 `.so` 字节；随后回退到 race（每块 ≤15 字节）时第一块 15 字节成功、第二块在 `0xf` 处 500 次失败。改为对 `use_helper` 路径始终按 **16 字节分块**写入（每个 TLS 记录只落一块），`crash_dump64`/`libc++` 的 `use_helper=0` 路径不受影响。实测 660 个 16 字节块 + 1 个 8 字节尾块全部回读校验通过。
2. **清理阶段挂死**：hook 成功、KernelSU late-load 后，`crash_dump64` 的页缓存补丁会被回收回原始 ELF，清理阶段 `restoring vendor carrier` 再调用它时会启动未补丁的 `crash_dump64`（立刻退出 0、不写 pipe），父进程 `splice` 空管道永久阻塞（`pipe_wait_readable`）。修复三处：`patch_file_dw` 的 pipe 读端设 `O_NONBLOCK`；`use_helper` 写前用完整 helper 镜像校验 `crash_dump64` 是否仍是补丁态，若已被回收则自动重新写入 bridge；清理时若当前命名空间可见 `/system/bin/su` 且可用，则通过 root `drop_caches` 让页缓存回落磁盘原字节（此机 `su` 挂载对部分进程命名空间不可见时自动走回 bridge 恢复路径）。`verify` 增加 `su -c id` 判定：SELinux Enforcing 但 `su` 给出 uid=0 也算成功。

清理与恢复验证：修复后的 `stage1` 退出码 0；`libc++.so` 的 trampoline/shellcode、vendor 载体、`crash_dump64` 回读均为原始字节；adb 新开 shell 执行 `su -c id` 仍为 root。重启后 `/system/bin/su` 消失、SELinux 回到 Enforcing，确认 root 为内存态。

注意：

- **App 内的 root shell**：`stage1` 成功后，在首页点「Root 交互 shell (su)」或控制台底部点「Root shell」（等价执行 `su`），输入框即可用；实测 `id` 回显 `uid=0(root) gid=0(root) groups=0(root) context=u:r:ksu:s0`，`exit` 后提示「Root 会话已退出 (exit 0)」。也可在 `adb shell` 或 Termux 中运行 `su` / `su -c id`。注意 `shell` / `shell id` 是 Stage 0 的 netd shell，未成功 `setup` 时会报 `cannot authenticate to 127.0.0.1:45678 (run setup first?)`，与 `su` 会话无关。
- root 仅本次开机有效；重启恢复干净状态。**不要在 su shell 中执行 `setenforce 1`**（上游警告）。
- 本机 `/vendor/lib64/libstagefright_aidl_bufferpool2.so` 页缓存在 root 达成前处于被替换为 `dfroot.ko` ELF 的状态；正常结束会恢复，若中途强杀进程/取消执行，请重启设备清除页缓存补丁，再重跑 `stage1`。

---

## 致谢与许可

- 本仓库中原创的 Android App 封装代码、UI 与文档以 **GPL-3.0** 发布，完整条款见 [`LICENSE`](LICENSE)。
- [HoneyWhiteCloud/DirtyWrap-Android](https://github.com/HoneyWhiteCloud/DirtyWrap-Android) — 攻击链源码、单文件二进制与文档，**GPL-2.0**，版权归原作者所有（见 [`LICENSE-DirtyWrap-Android`](LICENSE-DirtyWrap-Android)）。仓库内置的 `app/src/main/jniLibs/arm64-v8a/libdwroot.so`、`patches/` 中针对上游的补丁及其衍生内容仍按 **GPL-2.0** 授权，并非 GPL-3.0；它们作为独立可执行载荷随 APK 一同分发。
- [HmnDev-Tech/shevery](https://github.com/HmnDev-Tech/shevery) — 视觉与交互设计参考。
- [RikkaApps/Shizuku](https://github.com/RikkaApps/Shizuku) — Shizuku API 13.1.5（Apache-2.0）。
