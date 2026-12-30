# 节点链 NodeTree

一个把「问题 → 答案 → 下一个问题」的分支链路交给用户自己搭建的测试 App。

搭好一条链，跑一遍，得到「通过 / 未通过 / 中性」的结论。典型场景是按年龄、性别等条件把人分流到不同的题目上，比如新生入学评估。

Kotlin + Jetpack Compose，数据以 JSON 文档形式存在应用私有目录，不依赖任何后端。

---

## 环境要求

| 项 | 版本 | 说明 |
|---|---|---|
| Android Studio | 2026.1.3 或更新 | 需要能识别 AGP 9 的版本，旧版本打不开这个工程 |
| JDK | 17+ | 用 Studio 自带的 JBR 即可，不必单独装 |
| Android SDK Platform | **android-37.0** | `compileSdk = 37`，缺这个平台无法编译 |
| Gradle | 9.5.0 | 由 wrapper 自动下载，不用手动装 |

运行设备需要 **Android 12（API 31）或更高**。

### 工具链版本

这套组合是配对验证过的，升级任何一项前建议先跑通 `./gradlew build`：

```
AGP            9.3.0
Kotlin         2.2.10
Gradle         9.5.0
Compose BOM    2026.02.01
```

---

## 首次构建

### 1. 配置 SDK 路径

仓库里**没有** `local.properties`（它含本机绝对路径，不应提交）。在项目根目录新建：

```properties
sdk.dir=C\:/Users/你的用户名/AppData/Local/Android/Sdk
```

macOS / Linux：

```properties
sdk.dir=/Users/你的用户名/Library/Android/sdk
```

> **Windows 用户注意**：盘符后面的冒号必须转义成 `\:`，路径分隔符建议直接用正斜杠。
>
> 写成 `C:\Users\...`（未转义的反斜杠）会让 Gradle 报一句毫无线索的
> `java.io.IOException: Invalid file path`；只写 `C:/Users/...`（冒号没转义）能编译过，
> 但 lint 会报 `PropertyEscape` 错误。两个坑都踩过，照上面的格式写最省事。

用 Android Studio 打开工程的话，这个文件会自动生成，可跳过这一步。

### 2. 命令行构建需要设 JAVA_HOME

Studio 内部构建用的是自带的 JBR，命令行不会自动继承。先指向它：

```powershell
# Windows PowerShell
$env:JAVA_HOME = "E:\AndroidStudio\jbr"     # 换成你的 Studio 安装路径
```

```bash
# macOS
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
```

### 3. 构建

```bash
./gradlew assembleDebug        # 打 debug 包
./gradlew installDebug         # 直接装到已连接的设备
./gradlew testDebugUnitTest    # 跑单元测试
./gradlew lintDebug            # 静态检查
```

产物在 `app/build/outputs/apk/debug/app-debug.apk`。

首次构建需要联网拉依赖。`settings.gradle.kts` 里已经把**阿里云镜像**配在前面、官方源托底，国内网络下不用额外配代理。

---

## 关于 release 构建

`./gradlew assembleRelease` 能成功，但产出的是 `app-release-unsigned.apk` —— **未签名，装不上**，会报 `INSTALL_PARSE_FAILED_NO_CERTIFICATES`。

debug 包由 AGP 用调试证书自动签名，所以日常开发不用管签名。要发布则需自行配置 release 签名：生成 keystore、把密码放进不提交的文件（`local.properties` 或 `keystore.properties`，两者都已在 `.gitignore` 里）、在 `app/build.gradle.kts` 中接上 `signingConfig`。

代码混淆当前是关闭的（`optimization { enable = false }`）。发布前建议打开，包体大约能再小三到四成，但要实测一遍。

---

## 模拟器

工程本身不限定设备，但要在低版本上验证兼容性，建议至少备一个 API 31 的镜像：

```bash
sdkmanager "system-images;android-31;google_apis;x86_64"
sdkmanager "system-images;android-36;google_apis;x86_64"
```

Windows 上模拟器依赖 WHPX 硬件加速，可以先自检：

```bash
emulator -accel-check
```

---

## 项目结构

```
app/src/main/java/com/example/nodechain/
├── MainActivity.kt          入口 Activity
├── NodeChainApp.kt          Application + 导航图
├── data/
│   ├── Models.kt            数据模型、链路校验与遍历（纯函数，单元测试主要覆盖这里）
│   └── ChainStore.kt        单例存储：StateFlow + JSON 落盘，编辑即保存
└── ui/
    ├── home/                首页：节点链列表
    ├── editor/              链编辑、节点编辑、链路预览树
    ├── run/                 测试执行与结果
    ├── history/             测试历史
    ├── transfer/            导入导出
    ├── about/               环境自检页
    └── common/              可复用组件
```

### 数据存储

没有用 Room。节点链本质是个带分支的文档而非关系表，用 JSON 更贴合，也省掉 KSP 那层构建复杂度。

两个文件，位于应用私有目录 `files/`：

- `chains.json` —— 所有节点链
- `history.json` —— 测试记录（含测试级批注）

编辑是即时生效的：内存中的 `StateFlow` 立刻更新，落盘做 300ms 防抖，所以界面上没有「保存」按钮。

---

## 改代码前值得知道的几件事

这几条是踩过坑之后定下的约定，照着走能少走弯路。

**输入框统一用 `ui/common/AutoSaveTextField`**，不要直接写 `OutlinedTextField(value = store里的值)`。StateFlow 的回传慢一帧，直接双向绑定在快速输入时会丢字符、跳光标。

**图标只用 `material-icons-core`**。Compose BOM 2026.02.01 起 material3 不再传递依赖图标库，所以要显式声明（版本由 BOM 管）。core 包不含 `ExpandMore`、`ContentCopy`、`History` 等，它们在 extended 里，而 extended 有好几 MB —— 不值得为一两个图标引入。core 里基本都有等价的：`ExpandMore` → `KeyboardArrowDown`，`History` → `DateRange`。

**自适应图标必须留在 `mipmap-anydpi-v26/`**。lint 的 `ObsoleteSdkInt` 会建议把 `-v26` 去掉（因为 minSdk 已是 31），但照做会让 aapt2 资源链接失败，清理重建也救不回来。这条检查已在 `build.gradle.kts` 里单独关闭。

**AGP 9 的 DSL 和 8.x 不一样**，按旧写法改会直接编译失败：

- `compileSdk` 是块语法：`compileSdk { version = release(37) }`
- **不需要**声明 `org.jetbrains.kotlin.android` 插件，Kotlin 支持已内建进 AGP
- 混淆开关是 `buildTypes { release { optimization { enable = false } } }`

---

## 测试

```bash
./gradlew testDebugUnitTest
```

单元测试集中在 `ChainLogicTest`，覆盖链路校验与遍历这些纯逻辑：可达性、断头路检测、成环不死循环、序列化往返、旧版本记录的向后兼容、导入导出的格式识别。

UI 层没有插桩测试。

## 悬浮节点链入口与系统小窗

打开指定软件时，屏幕右上角会出现所选节点链的入口。点击后，节点链会请求系统用独立小窗打开测试，原软件留在下层。窗口大小和操作按钮由系统决定。

### 启用和停用

所有目标软件共用一组入口，最多两个，按添加顺序并排显示。轻点打开对应节点链，拖动任意一个可移动整组。位置默认在右上角，松手后自动记住，横竖屏切换时按可用屏幕比例调整。

1. 在节点链首页打开右上角菜单，选择「悬浮入口」。
2. 按软件名称选择一个或多个目标应用，点击「添加节点链入口」选择已配置起始节点的链。需要第二个入口时再添加一次。
3. 依次开启「显示在其他应用上层」和「使用情况访问权限」。前者允许显示入口，后者用于判断当前打开的软件。
4. 返回设置页，点击「保存并启用」。若显示「等待监测时段」，无需再次启用。看到「正在监测」后，打开目标应用，点击右上角入口。点击「退出测试」可关闭节点链窗口。
5. 点击入口旁的「移除」，再点「保存修改」。移除最后一个入口后可点「清空入口并停用」。这些操作均保留节点链和测试历史。
6. 如需暂时关闭，点击「停用悬浮入口」即可停止监测并移除通知，已保存的选择会保留。

应用在本机读取已安装应用列表。节点链数据保存在应用私有目录中，当前版本未申请网络权限。

### 自动恢复和控制中心

启用后按手机本地时间自动监测，周一至周五 08:00–16:00、20:00–23:00，结束时刻不包含在内。不区分法定节假日和调休。其他时间停止监测服务、移除入口并暂停每小时自检，保留下次启动计划。手动停用会取消计划。正常打开节点链和答题不受时段限制。

锁屏或熄屏暂停轮询，解锁后立即检查。目标软件在前台时，均衡模式每 4 秒检查一次，省电模式每 8 秒检查一次。其他软件从 5 秒逐步放宽至 10 秒、15 秒，停留 5 分钟后分别放宽至 20 秒、30 秒。打开目标软件后可能需要等待一轮检查。

**为什么需要「闹钟和提醒」权限？** 这项权限可选。节点链仅用它来安排监测服务的启动和停止，例如周一 08:00 启动、16:00 停止。定时切换不会响铃、振动、弹出闹钟界面或修改手机已有的闹钟。监测中断时的恢复通知由通知权限单独控制。

在「悬浮入口」中授权可减少定时偏差。不授权也能使用，系统会采用非精确定时，监测可能延迟启动。无论是否授权，定时任务都不会主动唤醒深度休眠的设备，设备唤醒后会按当时的时间判断是否需要监测。

监测时段约每 1 小时自检一次。手机重启并解锁或应用更新后也会检查。服务已运行时跳过，主动停用时取消任务。后台自检发现服务刚被回收时会先自动重试几次，成功启动后不需要点击通知。无需登录账户。省电策略可能推迟自检，强行停止应用后请手动重新打开。

在控制中心编辑快捷开关，添加「节点链监测」。亮起时点击会停用监测并取消计划，包括「等待监测时段」状态。关闭时点击会按已保存的选择启用计划。首次使用请先在应用内完成配置。

建议允许通知。若连续重试仍被系统拒绝后台启动，才会显示恢复提醒，点击后会获得一次用户启动机会。缺少权限时请进入「悬浮入口」补齐权限。最近 8 条监测记录保存在本机。

### 可选的手动恢复入口

启用悬浮入口后，打开「节点链」会检查监测服务。也可以点击通知中的「点此恢复监测」，检查完成后会自动退出。

如果手机自动化任务原来选择了「恢复监测」，请改为打开「节点链」。这会显示应用首页。

### 常见问题

- **有通知但没有入口**。检查两项权限和目标应用选择。部分页面会主动隐藏第三方悬浮窗，可用 Chrome 对照测试。
- **点击后回到原软件**。显示悬浮入口和启动系统自由窗口是两项独立能力。如果系统按全屏启动，节点链会提示后关闭本次任务。可以从系统多任务菜单或侧边栏手动打开节点链，再选择测试。
- **隔夜监测中断**。在「悬浮入口」页面查看运行状态和最近一次应用进程退出记录。该记录涵盖整个应用，不能单独证明监测中断的原因。若经常中断，可通过「查看电池优化设置」调整节点链的电池策略，耗电可能增加。

### 兼容性与验证范围

监测采用 specialUse 前台服务。服务被系统回收后，START_STICKY 允许系统尝试重建。重新打开节点链时，应用也会检查启用状态和权限并尝试恢复。系统不保证持续运行，强制停止或重启手机后可重新打开节点链。

小窗启动使用非公开的窗口模式参数，系统可能忽略或拒绝请求。不同设备的支持情况可能不同，目前仅在模拟器上验证过。

在 Android 16 Pixel 9 模拟器上，开启自由窗口支持后，从 Chrome 点击入口可打开第一题，系统任务显示为 freeform，Chrome 同时可见。关闭小窗后焦点回到 Chrome。默认未开启自由窗口支持时，系统按全屏启动，应用随后退回 Chrome。另已验证主动停用和模拟进程终止后的服务恢复，尚未验证实体机隔夜运行。
