<p align="center">
  <img src="src/main/resources/logo.png" width="220" alt="Nana Music Player logo">
</p>

<h1 align="center">Nana Music Player</h1>

<p align="center">听到爱听的音乐 想起熟悉的你⌯˃ ᵕ ˂⌯ಣ</p>

Minecraft 1.21.1 的 NeoForge 音乐播放器模组。它在游戏内直接连接 QQ 音乐，提供搜索、歌单、播放、逐字歌词和多人「音乐房间」，并使用 Lumina UI 构建完整的游戏内界面。

所有 QQ 音乐请求都由模组内的 Java 代码直接完成，不需要本地 Python 服务或额外 API 进程。

问题反馈在Q群哦:1079119453

**当前版本：1.0.0**  
**作者：[奈奈白花](https://github.com/llloli)**

## 功能

| 模块 | 内容 |
| --- | --- |
| 账号 | 扫码登录、Cookie 登录、凭证刷新；登录状态持久化到本地 |
| 发现与歌单 | 发现（猜你喜欢）；我喜欢、百万收藏、每日 30 首、最近播放；自建歌单与收藏歌单 |
| 搜索 | 歌曲搜索，以及歌单 / 专辑 / 歌手分类搜索与详情页 |
| 播放 | 播放 / 暂停、上一首 / 下一首、进度、音量；顺序 / 随机 / 单曲循环；RQ / HQ / SQ 音质及失败降级；下一首预下载；歌曲缓存；无版权歌曲跳过；正在播放队列 |
| 歌词 | QRC 逐字歌词与翻译；屏幕歌词 HUD（颜色、描边、泛光、内发光、进度渐变、波浪 / 3D 碎片预设）；位置可拖动调整 |
| 音乐房间 | 创建 / 加入 / 邀请、成员与权限、共享歌单、审批、同步播放（需要服务端或联机主机也安装本模组） |
| 消息与分享 | 房间、分享与审批通知；把歌曲分享给在线玩家或全服，或从消息卡片加入当前播放队列 |
| 界面 | 自定义背景图、图片位置裁切与模糊、图片选择器、跟随游戏 GUI 缩放或自定义缩放；队列页、消息页、关于卡片 |
| 天气特效 | 播放器主窗口内的体积云、雨雪粒子、容器与窗口底边积雪、屏幕水痕与分叉闪电；随客户端世界天气和生物群系降水变化（默认关闭） |
| 设置 | 歌单（百万收藏 / 每日 30 首推荐开关）、屏幕歌词、主题外观、歌曲缓存、键位、模组日志 |

## 环境

| 项目 | 要求 |
| --- | --- |
| Minecraft | 1.21.1 |
| NeoForge | 21.1.230+ |
| Java | 21 |
| Caxton（可选） | 0.6.4 ~ 0.6.x，提供 MSDF 图集以提升歌词字体清晰度 |

## 安装

本仓库为源码仓库，不提交构建产物。先按下方「从源码构建」生成 `build/libs/nanamusicplayer-1.0.0.jar`，然后：

1. 安装 Minecraft 1.21.1 和 NeoForge 21.1.x。
2. 将 `nanamusicplayer-1.0.0.jar` 放入游戏的 `mods/` 目录。
3. 启动游戏，按 **F9** 打开播放器窗口。

- 使用「音乐房间」时，服务端或联机主机也需要安装本模组。
- 安装 Caxton 后歌词会使用其 MSDF 图集渲染；不安装时自动回退到原版字体。

## 从源码构建

需要 JDK 21 和网络连接（首次构建需要下载 NeoForge / Minecraft 以及可选的 Caxton 编译依赖）。

```powershell
git clone https://github.com/llloli/NanaMusicPlayer.git
cd NanaMusicPlayer
.\gradlew.bat build
```

Linux / macOS 使用：

```bash
./gradlew build
```

- 构建产物：`build/libs/nanamusicplayer-1.0.0.jar`。
- 依赖已缓存时可加 `--offline`。
- 仓库包含 `lumina-ui/` 源码和预构建的 `libs/luminaui-neoforge-1.21.1-1.0.0.jar`。修改 Lumina UI 后需要重新构建并替换该 jar。
- Caxton 是可选 `compileOnly` 依赖：本地 `run/mods/` 存在对应 jar 时优先使用，否则从 Modrinth Maven 获取；无论哪种来源都不会打进发布 jar。
- `gradle.properties` 默认不启用本机代理；如网络环境需要代理，取消其中对应行的注释并填写端口。
- 运行开发客户端：`.\gradlew.bat runClient`，进入游戏后按 **F9** 打开界面。

## 使用

- 默认按 **F9** 打开 / 关闭播放器窗口；弹窗打开时按 **Esc** 只关闭弹窗。快捷键可在 设置 → 键位 中修改。
- 主窗口天气特效默认关闭，可在 设置 → 主题外观 中开启；开启后可用 `/nmp weather clear|cloudy|rain|snow|thunder|rain_thunder|snow_thunder|auto` 预览不同天气（预览仅本次会话有效，不写配置）。
- 点击标题栏头像打开账号资料卡，可扫码登录或粘贴 Cookie。
- 左下角汉堡菜单包含「关于 / 设置 / 退出登录」；关于卡片显示作者、当前版本、界面库与协议。
- 歌曲菜单支持分享给在线玩家或服务器；房间中的邀请、加入申请和歌曲增删审批会出现在消息页。
- 搜索直接结果与歌曲消息卡片支持把歌曲插入当前队列并立即播放；房间内使用房间队列。

## 配置与数据

配置文件为 `<gameDir>/config/nanamusicplayer-client.toml`，由 NeoForge 客户端配置系统生成。大部分选项可在游戏内设置页修改并即时保存。

| 分组 | 内容 |
| --- | --- |
| `[playback]` | 音量、播放模式、歌词开关、下一首预下载、音质 |
| `[music]` | 用于加载“我的歌单”的 QQ 号 |
| `[recommend]` | 百万收藏 / 每日 30 首推荐歌单开关 |
| `[lyric]` | 歌词颜色、位置、字号、行数、描边、泛光、内发光、渐变与效果预设 |
| `[appearance]` | 背景图、背景模糊、天气特效开关（默认关闭）、GUI 缩放、主界面标题、图片选择器路径 |
| `[cache]` | 歌曲缓存上限（`none` / `1G` / `2G` / `5G`） |
| `[debug]` | `logEnabled`，开启 DEBUG 级详细日志 |

游戏实例数据位于 `<gameDir>/nanamusicplayer/`：

- `cache/`：音频、封面、歌单 / 歌曲 / 登录 / 消息等元数据、歌词缓存；
- `background/`：播放器背景图副本；
- `device.json`：QIMEI 使用的设备档案；
- `privacy.id`：用于定位用户数据目录中的隐私主密钥。

登录凭证、设备档案、歌单 / 歌曲 / 消息等元数据及配置中的 `qqUin` 均使用 AES-GCM 加密保存。主密钥位于用户数据目录的 `NanaMusicPlayer/instances/<instance-id>/privacy.key`（Windows 为 `%LOCALAPPDATA%`，Linux 为 XDG 数据目录，macOS 为 Application Support）；Windows 下优先使用当前用户的 DPAPI 保护。

- 不要分享或提交 `cache/meta/login.json`；旧版明文文件会在启动时自动迁移并加密。
- `device.json` 可能被 QQ 音乐识别为设备身份，**不要随手删除**。
- 删除 `privacy.id` 或外部主密钥会导致已有加密数据无法解密。

## 已知限制

- 音乐房间状态只保存在服务端内存中，服务器重启后清空；同步播放依赖发起方提供的音频链接。
- 设置 → 歌单页目前只有推荐歌单开关；房间设置目前只有加歌 / 删歌审批开关与删除房间（改名入口在房间标题旁），暂无人数上限、默认权限等更细配置。
- 仅支持扫码与 Cookie 登录，不支持手机号 + MQTT 登录。
- QQ 音乐接口没有公开文档，上游 module / method / 参数或签名变化可能导致部分功能暂时失效。
- 未安装 Caxton 时歌词回退到原版字体，放大后清晰度会下降。
- 目前没有自动化测试，接口与界面主要靠手动回归。
- 天气特效仅作用于播放器主窗口的视觉效果，不会修改服务端天气；下界、末地以及没有天空光照的自定义维度不显示天气。

## 许可证

本模组自身代码采用 **GPL-3.0-only**，完整文本见 [LICENSE](LICENSE)。随模组分发的第三方组件许可见 [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)，完整许可文本位于 `LICENSES/`：

- Lumina UI：LGPL-3.0-only
- MP3SPI / JLayer / Tritonus Share / jFLAC Codec：LGPL-2.1-or-later；Tritonus Share 部分文件为 BSD-2-Clause，jFLAC Codec 部分文件为 Apache-2.0
- Caxton：可选集成，MIT，不随本模组打包

接口协议、签名、QRC 解密与响应解析逻辑参考了 [QQMusicApi](https://github.com/l-1124/QQMusicApi)（Luren / L-1124，参考版本 0.9.0，GPL-3.0-or-later，未随本模组打包）。QQ 音乐平台与音乐内容由腾讯音乐娱乐集团提供；本项目为非官方工具，音乐内容版权归原作者所有。

## 第三方组件与致谢

- [QQMusicApi](https://github.com/l-1124/QQMusicApi)：QQ 音乐接口协议、签名、QRC 解密与响应解析的参考实现（Luren / L-1124，0.9.0，GPL-3.0-or-later）
- [Lumina UI](https://github.com/ssbaxys/lumina-ui)：游戏内界面库（LGPL-3.0-only）
- [soundlibs](https://github.com/pdudits/soundlibs)：MP3SPI、JLayer、Tritonus Share（LGPL-2.1-or-later）
- [jFLAC](https://github.com/nguillaumin/jflac)：FLAC 解码（LGPL-2.1-or-later / Apache-2.0）
- [Caxton](https://gitlab.com/Kyarei/caxton)：可选 MSDF 字体支持（MIT）

## 反馈与贡献

问题和建议请提交到 [GitHub Issues](https://github.com/llloli/NanaMusicPlayer/issues)。欢迎提交 Pull Request。
