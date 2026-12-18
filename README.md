# 月下狼局 · MoonTable

**[下载安卓版 APK（v1.1.0）](https://github.com/YuanGangzheng/MoonTable/releases/download/v1.1.0/MoonTable-1.1.0.apk)** · **[Releases · 查看所有版本](https://github.com/YuanGangzheng/MoonTable/releases)**

一款适合 **6–12 人面对面玩狼人杀** 的 Android 电子主持。房主也可以参局，手机负责发牌、播报、计时和结算。全桌连接同一 Wi-Fi 或手机热点即可开局，无需注册或连接互联网。

对局预设包含白狼王守卫、狼美人守卫、熊与白痴、狼美人白痴、预女猎守和 6 人快速局。也可以自行调整角色数量。

## 怎么玩

1. 每人准备一台 Android 8.0 或更高版本的手机，安装同一版本的应用。
2. 房主创建房间，设置角色、胜利条件、警长竞选和各环节时长。其他人填写昵称、选择头像，扫码或输入房间码加入。
3. 房主手机保持在前台并外放主持语音。每晚全员确认闭眼，守卫、狼人、狼美人、女巫、预言家依次行动；缺少狼美人的板子会自动略过该角色行动。

狼人可拖动箭头无声商议、投票决定目标。白天支持轮流发言、匿名投票、平票复投和警徽移交。出局玩家可以查看完整身份与行动记录，结束后全员可复盘。

**一个人想试用？** 首页进入「功能校验模式」，开启校验桌后可以切换座位、补齐当前阶段、快进计时或连续演练。详见 [使用说明](docs/使用说明.md)。

## 从源码构建

准备 JDK 21、Android SDK Platform 35、Build Tools 35.0.0。用 Android Studio 打开仓库根目录，或设置 `ANDROID_HOME` 后运行：

```sh
git clone https://github.com/YuanGangzheng/MoonTable.git
cd MoonTable
./gradlew :game:test :app:testLocalUnitTest :app:assembleLocal
```

Windows PowerShell 下使用 `.\gradlew.bat :game:test :app:testLocalUnitTest :app:assembleLocal`。建议使用纯英文路径。首次构建需联网下载 Gradle 和依赖。测试签名安装包位于 `app/build/outputs/apk/local/app-local.apk`。

## 项目结构

- [game](game)：Kotlin 规则引擎、状态切换、计时和按座位分发的视图。
- [app](app)：Jetpack Compose 界面、局域网房间、二维码、音频与校验模式。房主设备托管整局状态，需要信任房主；退出房主进程会结束本局。
- [tools](tools)：主持台词和音频生成脚本。构建应用时可直接使用内置的 48 段中文语音和夜间配乐，无需安装 Python。

## 音频与许可

主持语音使用 [Kokoro v1.1 中文模型](https://huggingface.co/hexgrad/Kokoro-82M-v1.1-zh) 合成。重新生成时，安装 NumPy、SoundFile、PyTorch、Kokoro 和 Misaki 中文支持，运行 `python tools/render.py <模型目录>`。仓库不含模型权重或声音嵌入。夜间循环配乐由 [night.py](tools/night.py) 合成，安装 NumPy 和支持 libvorbis 的 FFmpeg 后可运行 `python tools/night.py` 重新生成。

项目采用 [MIT 许可证](LICENSE)。Gradle Wrapper 和第三方依赖遵循各自的许可证。
