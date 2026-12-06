# SideScreen notice

Frame includes source files from [SideScreen](https://github.com/tranvuongquocdat/SideScreen), Copyright (c) 2025 Side Screen, licensed under the MIT License. The original license is in [LICENSE](LICENSE).

The copied Android protocol, codec, and utility sources are under `app/src/main/java/com/sidescreen/app/`. The copied Mac virtual display, capture, encoding, and streaming sources are under `mac-bridge/SideScreenHost/`. Frame's Android display panel and Mac host controller integrate those sources into the existing Frame apps. The display is authenticated over the local network; the upstream protocol does not encrypt stream contents.
