# PacketTranslater

Fast Pack 的 Java 移植版，适用于 Minecraft Java Edition 的 ZIP 资源包和解压目录。使用上游版本表，涵盖 1.7.10 至 26.4 系列快照。可升级、降级或重新整理同版本资源包。

## 运行桌面版

在 Windows x64 上构建后，双击 `build/libs/PacketTranslater-1.0-SNAPSHOT.jar` 即可打开 Qt 窗口。这个 JAR 可以单独复制到别处，Qt 运行库随包提供。电脑需安装 64 位 Java 17 或更新版本，并将 `.jar` 关联到 Java。

若双击关联仍指向 Java 8，JAR 会自动查找 `JAVA_HOME`、`PATH` 和 `Program Files\Java` 中已安装的新版 Java。也可以通过 `java -jar` 运行。

```powershell
.\gradlew.bat build
java -jar .\build\libs\PacketTranslater-1.0-SNAPSHOT.jar
```

ZIP 发布包内的 `bin/PacketTranslater.bat` 也可启动应用。IntelliJ IDEA 委托 Gradle 运行 `org.packettranslater.Main`、`.\gradlew.bat run` 和打包都会准备同一份 Qt 6.8.3 运行库。首次使用时会下载并校验 Qt 文件，之后可使用缓存离线运行。

如需使用本机 Qt，设置 `QT_HOME` 或在 Gradle 命令中传入 `"-PqtHome=C:\Qt\6.8.3\msvc2022_64"`。未使用 Gradle 委托运行的 IDE 启动，以及 Windows x64 以外的平台，需要提供兼容的 Qt 6.8.x 运行库。 [QtJambi 安装说明](https://www.qtjambi.io/doc/md.jsp?md=First-Steps-With-QtJambi)

在桌面版中，点击「选择源包」，按住 Ctrl 或 Shift 可以同时选择 ZIP 和资源包文件夹。也可以把多个源包一起拖入窗口。批量转换共用同一个目标版本和输出格式。输出目录留空时，每个结果保存到各自源包旁。转换详情会列出每个源包的结果。

选中多个源包后，「同时转换」可设置并行任务数。默认同时转换 2 个，单核环境默认 1 个。设为 1 时按顺序转换，设置会在下次启动时保留。

## 命令行

```powershell
java -jar .\build\libs\PacketTranslater-1.0-SNAPSHOT.jar "old-pack.zip" "new-pack.zip" --to 1.21.4
java -jar .\build\libs\PacketTranslater-1.0-SNAPSHOT.jar --versions
```

ZIP 发布包或 `installDist` 可使用以下入口。

```powershell
.\build\install\PacketTranslater\bin\PacketTranslater.bat "old-pack.zip" "new-pack.zip" --from 1.8.9 --to 1.21.4
.\build\install\PacketTranslater\bin\PacketTranslater.bat "new-pack.zip" "legacy-pack" --to 1.8.9 --folder
.\build\install\PacketTranslater\bin\PacketTranslater.bat "new-pack.zip" --probe
.\build\install\PacketTranslater\bin\PacketTranslater.bat --help
```

省略输出路径时，程序在源包旁生成带目标版本的文件名。默认从 `pack.mcmeta` 读取源格式。1.11 与 1.12 共用格式号 3，程序按实际存在的床资源选择转换方式。遇到混合版本的包时可通过 `--from` 指定源版本。使用 `--report-json` 保存转换记录。

## 项目结构

- `org.packettranslater.core` 负责解包、转换流程、版本和报告。纹理、图像、模型及 JSON 处理在此包内实现。
- `org.packettranslater.cli` 负责参数解析和命令行输出。
- `org.packettranslater.desktop` 负责 Qt 窗口、文件选择、后台任务和状态展示。界面样式在 `src/main/resources/desktop/window.qss`。
- 两个入口共用转换核心和 `src/main/resources/fastpack/versions.json` 中的版本数据。

## 转换范围

- 重命名方块、物品及部分装备纹理，重写模型引用，保持纹理动画元数据，转换 `.lang` 与 JSON 语言文件。
- 重建床的实体 UV，从彩色床图集还原旧版分面，保留手工制作的床图集。旧立体床的背包视角按实际模型边界调整。
- 转换旧头颅模型名和默认玩家皮肤路径，支持新版特殊物品定义和玩家皮肤档案，并保留包内显式指定的固定贴图。
- 拆合 GUI 精灵和箱子图集，转换旧 Unicode 字体，迁移 MCPatcher／OptiFine 天空目录及附魔资源，备份并停用跨代着色器或应用包内目标版本变体。