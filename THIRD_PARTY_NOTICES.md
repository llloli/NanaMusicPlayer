# Nana Music Player 第三方许可声明

Nana Music Player 自身代码（除另有说明外）采用 **GPL-3.0-only** 许可，完整文本见
[LICENSE](LICENSE)，并附带 [Minecraft / NeoForge linking exception](LICENSE-EXCEPTION.md)。
Copyright (C) 2026 奈奈白花（Nana）。

## 随模组分发的开源组件

以下组件通过 NeoForge `jarJar` 随模组分发：

| 组件 | 版本 | 许可证 | 项目 / 源码 |
| --- | --- | --- | --- |
| Lumina UI | 1.0.0 | LGPL-3.0-only | <https://github.com/ssbaxys/lumina-ui> |
| MP3SPI | 1.9.5.4 | LGPL-2.1-or-later | <https://github.com/pdudits/soundlibs> |
| JLayer | 1.0.1.4 | LGPL-2.1-or-later | <https://github.com/pdudits/soundlibs> |
| Tritonus Share | 0.3.7.4 | LGPL-2.1-or-later；部分文件 BSD-2-Clause | <https://github.com/pdudits/soundlibs> |
| jFLAC Codec | 1.5.2 | LGPL-2.1-or-later；部分文件 Apache-2.0 | <https://github.com/nguillaumin/jflac> |

MP3SPI、JLayer、Tritonus Share 与 jFLAC 的大部分源码文件头声明的是
GNU Library/Lesser General Public License 第 2 版或更高版本；其 Maven POM 标注为
LGPL 2.1，因此这里统一按 `LGPL-2.1-or-later` 记录。Tritonus Share 中的
`FloatInputStream.java` 与 `FloatSampleInput.java` 使用 BSD-2-Clause（Florian Bomers）；
jFLAC Codec 中的 `FlacAudioFileReader.java` 使用 Apache-2.0（Copyright 2011 The jFLAC Project）。

Lumina UI 的 jar 内已携带 `COPYING` 与 `COPYING.LESSER`；本仓库的 `lumina-ui/`
子项目也包含其源码。其余解码库的完整源码可从 Maven Central 对应
`-sources.jar` 或上述项目仓库获取。

各组件版权声明：Lumina UI — SSbaxyS 及贡献者；MP3SPI / JLayer — JavaZOOM 及贡献者；
Tritonus Share — Matthias Pfisterer、Florian Bomers 及贡献者；jFLAC Codec — Josh Coalson、
David R. Robison、The jFLAC Project 及贡献者。具体版权与作者信息以各项目源码和发布包中的声明为准。

## 完整许可文本

- GPL-3.0-only：[LICENSES/GPL-3.0-only.txt](LICENSES/GPL-3.0-only.txt)
- Minecraft / NeoForge linking exception：[LICENSE-EXCEPTION.md](LICENSE-EXCEPTION.md)
- LGPL-3.0-only：[LICENSES/LGPL-3.0-only.txt](LICENSES/LGPL-3.0-only.txt)
- LGPL-2.1-or-later：[LICENSES/LGPL-2.1-or-later.txt](LICENSES/LGPL-2.1-or-later.txt)
- Apache-2.0：[LICENSES/Apache-2.0.txt](LICENSES/Apache-2.0.txt)
- BSD-2-Clause：[LICENSES/BSD-2-Clause.txt](LICENSES/BSD-2-Clause.txt)

## 可选集成与运行环境（不随本模组分发）

- Caxton 0.6.4+1.21.1 — MIT — <https://gitlab.com/Kyarei/caxton>；仅在已安装 Caxton 时使用其字形 API，未随本模组打包。
- NeoForge 21.1.262 — LGPL-2.1-only — <https://github.com/neoforged/NeoForge>；运行环境依赖。
- Minecraft — 专有软件，受 Minecraft EULA 约束；不随本模组分发。

本模组源码还使用 Minecraft/NeoForge 运行时提供的 Gson（Apache-2.0）、Log4j（Apache-2.0）、
JOML（MIT）、LWJGL（BSD-3-Clause）、SLF4J（MIT）和 JNA（Apache-2.0 OR LGPL-2.1-or-later）；
这些组件不随本模组分发，适用各自许可证。
