<p align="center">
  <img src="src/main/resources/logo.png" width="220" alt="Nana Music Player logo">
</p>

<h1 align="center">Nana Music Player</h1>

<p align="center">听到爱听的音乐，想起熟悉的你。</p>

Nana Music Player 是运行于 Minecraft 1.21.1 的 NeoForge 音乐播放器模组，支持在游戏内直接连接 QQ 音乐，提供搜索、歌单、播放、逐字歌词与多人音乐房间功能，界面基于 Lumina UI 构建。

所有 QQ 音乐请求均由模组内直接完成，无需本地 Python 服务或额外 API 进程。

**当前版本：1.1.1**  
**作者：[奈奈白花](https://github.com/llloli)**

## 功能

| 模块 | 内容 |
| --- | --- |
| 账号登录 | 扫码登录、Cookie 登录、 获取qq头像和昵称|
| 发现与歌单 | 猜你喜欢、我喜欢、百万收藏、每日 30 首、最近播放、自建歌单 |
| 搜索 | 歌曲、歌单、专辑、歌手分类搜索 |
| 播放 | 基础音乐播放、歌曲预加载、本地快速缓存 |
| 歌词 | 逐字歌词与翻译；屏幕歌词 HUD，支持个性化颜色、描边、泛光、内发光、进度渐变；水波与 3D 碎片歌词样式预设；拖动调整位置 |
| 音乐房间 | 创建、加入与邀请、成员与权限、共享歌单、审批、同步播放；使用该功能时，服务端或联机主机也需要安装本模组 |
| 消息与分享 | 房间、分享与审批通知；向在线玩家或全服分享歌曲；从消息卡片将歌曲加入当前播放队列；未读消息红点气泡 |
| 界面 | 主题颜色修改、自定义背景图、背景图模糊、自定义界面缩放；卡片式交互 |
| 动态天气特效 | 同步Minecraft天气状态，界面内渲染体积云、雨雪粒子、积雪、屏幕水痕、分叉闪电，昼夜变化 |
| 设置 | 歌单、屏幕歌词、主题外观、歌曲缓存、键位、模组日志 |
| 字体 | 安装 Caxton 后，可在 设置 → 主题外观 设置界面字体与歌词字体，可选跟随游戏字体； |

## 环境

| 项目 | 要求 |
| --- | --- |
| Minecraft | 1.21.1 |
| NeoForge | 21.1.230+ |
| Java | 21 |
| Caxton | 可选，0.6.4 至 0.6.x，安装后可使用字体切换功能 |

## 安装

本仓库不提交构建产物。请从 [Releases](https://github.com/llloli/NanaMusicPlayer/releases) 下载发布包，或按「从源码构建」生成 `build/libs/nanamusicplayer-1.1.0.jar`，然后：

1. 安装 Minecraft 1.21.1 和 NeoForge 21.1.x。
2. 将 `nanamusicplayer-1.1.0.jar` 放入游戏的 `mods/` 目录。
3. 启动游戏，按 **F9** 打开播放器窗口。

使用音乐房间功能时，服务端或联机主机也需要安装本模组。

## 从源码构建

需要 JDK 21 和网络连接。首次构建需下载 NeoForge、Minecraft 及可选的 Caxton 编译依赖。

```powershell
git clone https://github.com/llloli/NanaMusicPlayer.git
cd NanaMusicPlayer
.\gradlew.bat build
```

Linux 与 macOS 使用：

```bash
./gradlew build
```

- 构建产物：`build/libs/nanamusicplayer-1.1.0.jar`。
- 依赖已缓存时可添加 `--offline`。
- 仓库包含 `lumina-ui/` 源码和预构建的 `libs/luminaui-neoforge-1.21.1-1.0.0.jar`。修改 Lumina UI 后需重新构建并替换该 jar。

## 使用

- 默认按 **F9** 打开或关闭播放器窗口；打开主界面后可按 **空格** 播放或暂停。快捷键可在 设置 → 键位 中修改。
- 上一曲与下一曲默认使用 **Alt + ←** 和 **Alt + →**，可在 设置 → 键位 中修改。
- 天气特效默认关闭，可在 设置 → 主题外观 中开启。
- 字体文件夹目录 `<gameDir>/nanamusicplayer/fonts/` 。将 `.ttf` 或 `.otf` 字体文件放入该目录后，即可在 设置 → 主题外观 的“界面字体”和“歌词字体”下拉框中选择。选择“跟随游戏”会跟随当前 Minecraft 字体及资源包字体；下拉框中已缓存的字体会显示为绿色。首次生成字体图集可能需要 1-2 分钟，时长由设备 CPU 性能决定。
- 点击标题栏头像打开账号资料卡，可扫码登录或粘贴 Cookie登录。
- 点击歌曲更多或者右键歌曲可使用更多功能。
- 创建房间后可邀请玩家加入房间以同步听歌。

## 配置与数据

配置文件位于 `<gameDir>/config/nanamusicplayer-client.toml`，由 NeoForge 客户端配置系统生成。

| 分组 | 内容 |
| --- | --- |
| `[playback]` | 音量、播放模式、歌词开关、预下载、音质 |
| `[music]` | QQ 号 |
| `[recommend]` | 百万收藏与每日 30 首推荐歌单开关 |
| `[lyric]` | 歌词颜色、位置、字号、行数、描边、泛光、内发光、渐变与效果预设 |
| `[appearance]` | 背景图、背景模糊、天气特效开关、GUI 缩放、主界面标题、图片选择器路径、界面字体与歌词字体；天气特效默认关闭 |
| `[cache]` | 歌曲缓存上限，可选 `none`、`1G`、`2G`、`5G` |
| `[debug]` | `logEnabled`，开启 DEBUG 详细日志 |

字体文件位于 `<gameDir>/nanamusicplayer/fonts/`，仅读取该目录下的 `.ttf` 与 `.otf` 文件；Caxton 图集缓存位于 `<gameDir>/caxton_cache/`。

游戏实例数据位于 `<gameDir>/nanamusicplayer/`：

- `cache/`：音频、封面、歌单、歌曲、登录、消息等元数据与歌词缓存；
- `background/`：播放器背景图副本；
- `device.json`：QIMEI 使用的设备档案；
- `privacy.id`：用于定位用户数据目录中的隐私主密钥。

登录凭证、设备档案、歌单、歌曲、消息等元数据及配置中的 `qqUin` 均使用 AES-GCM 加密保存。主密钥位于用户数据目录的 `NanaMusicPlayer/instances/<instance-id>/privacy.key`。Windows 下位于 `%LOCALAPPDATA%`，Linux 下位于 XDG 数据目录，macOS 下位于 Application Support；Windows 环境优先使用当前用户的 DPAPI 保护。

- `device.json` 可能被 QQ 音乐识别为设备身份，请勿删除。
- 删除 `privacy.id` 或外部主密钥会导致已有加密数据无法解密。

## 许可证

本模组自身代码采用 **GPL-3.0-only**，完整文本见 [LICENSE](LICENSE)。在此基础上附带 [Minecraft / NeoForge 链接例外](LICENSE-EXCEPTION.md)：该例外依据 GPLv3 第 7 条提供额外许可，允许将本模组与 Minecraft、NeoForge 链接并分发，不改变 GPL 正文，也不改变 Minecraft、NeoForge 各自的许可条款。随模组分发的第三方组件许可见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)，完整许可文本位于 `LICENSES/`：

- Lumina UI：LGPL-3.0-only。
- MP3SPI、JLayer、Tritonus Share、jFLAC Codec：LGPL-2.1-or-later。Tritonus Share 部分文件采用 BSD-2-Clause，jFLAC Codec 部分文件采用 Apache-2.0。
- Caxton：可选集成，MIT，不随本模组打包。

接口协议、签名、QRC 解密与响应解析逻辑参考了 [QQMusicApi](https://github.com/l-1124/QQMusicApi)。该项目由 Luren 与 L-1124 开发，参考版本 0.9.0，采用 GPL-3.0-or-later，未随本模组打包。QQ 音乐平台与音乐内容由腾讯音乐娱乐集团提供；本项目为非官方工具，音乐内容版权归原作者所有。

## 第三方组件与致谢

- [QQMusicApi](https://github.com/l-1124/QQMusicApi)：QQ 音乐接口协议、签名、QRC 解密与响应解析的参考实现。作者 Luren 与 L-1124，参考版本 0.9.0，许可 GPL-3.0-or-later。
- [Lumina UI](https://github.com/ssbaxys/lumina-ui)：游戏内界面库。许可 LGPL-3.0-only。
- [soundlibs](https://github.com/pdudits/soundlibs)：MP3SPI、JLayer、Tritonus Share。许可 LGPL-2.1-or-later。
- [jFLAC](https://github.com/nguillaumin/jflac)：FLAC 解码。许可 LGPL-2.1-or-later 与 Apache-2.0。
- [Caxton](https://gitlab.com/Kyarei/caxton)：可选 MSDF 字体支持。许可 MIT。

## 反馈与贡献

问题和建议请提交至 [GitHub Issues](https://github.com/llloli/NanaMusicPlayer/issues)。问题反馈群：1079119453。欢迎提交 Pull Request。
