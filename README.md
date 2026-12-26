# Lynkco CarLink

专为**领克 820A 车机（Android 9 / API 28）**打造的纯 Kotlin 自研 **ICCOA 2.0 / 3.0** 无线手机互联应用，支持 **vivo Jovi InCar**、**小米 CarWith**、**OPPO Car+ 车联**无线投屏与领克全液晶仪表屏联动。

[![License: CC BY-NC-SA 4.0](https://img.shields.io/badge/License-CC%20BY--NC--SA%204.0-lightgrey.svg)](LICENSE)

---

## 核心特性

- **纯 Kotlin 自研协议栈**：完整实现 BLE 发现广播、ECDH/ECDSA + HKDF AES-128-GCM 认证、ICCOA 2.0 双屏通道（`7236` + `7246`）、WFD RTSP/RTP H.264 硬解、UIBC 触控回传与 TCP `57229` 音频流，零闭源 SDK 依赖，R8 裁剪后 Release APK 仅 **2.4 MB**。
- **双屏布局方案自由切换**：
  - **方案 2（车载桌面 + 仪表导航卡）**：中控运行完整横屏车载桌面，仪表实时同步领克风格 TBT 转向导航卡片。
  - **方案 3（融合桌面 + 仪表独立高德）**：中控默认「左侧竖屏手机镜像 + 右侧 vivo 融合小屏主页」，导航时仪表自动切入 3D 高德地图直投；中控切应用或退后台不中断仪表导航。
- **4 套领克 820A 专属仪表主题**：`战斗机 HUD` / `极简全景` / `赛博机甲` / `超跑圆表`，严格避让原车 A–H 显示区，接入实车 AdaptAPI **车速、四轮胎压（bar）、四门/机盖/尾门、空调与媒体信息**，支持视口缩放与 X/Y 实时微调。
- **5G 高帧率与防花屏解码引擎**：默认 5GHz 信道 149 + 60 FPS（中控/仪表双通道），集成 500ms 深输入队列、解码输出端无损丢旧帧、VSync 帧释放节拍器（`FrameReleasePacer`）与输出端 PTS 关键帧修复确认（`KeyframeRepairTracker`）。
- **820A 独立导航音频总线适配**：完整管理 `AudioFocusRequest`，导航播报纯净走 `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` 打开车机 `BUS01_NAV_GUIDANCE` 功放通道，播报结束自动释放临时焦点。
- **原厂增强桌面联动**：内置 `FusionAppsProvider`，可与 [lynkco-oem-enhancer](https://github.com/Bigcaibird/lynkco-oem-enhancer) 实时同步配对码、连接状态与融合应用列表。

---

## 使用指南与下载

- 详细安装、连接、双屏方案与常见问题请阅读：[用户使用指南（USER_GUIDE.md）](USER_GUIDE.md)
- 最新平台签名安装包请在右侧 **Releases** 页面下载（`v0.0.3`）。

---

## 本地构建

```bash
# 运行单元测试并构建 Release APK
./gradlew testDebugUnitTest assembleRelease
```

> 如需使用领克平台签名，可通过 `-PplatformKeyDir=<keystore目录>` 指定平台密钥目录，默认自动回退为 debug 签名。

---

## 开源协议（License）

本项目（包含全部源代码、界面设计、资源文件与文档内容）采用 **[Creative Commons Attribution-NonCommercial-ShareAlike 4.0 International（CC BY-NC-SA 4.0，知识共享 署名-非商业性使用-相同方式共享 4.0 国际）](LICENSE)** 协议开源：

- **必须署名（Attribution / BY）**：使用、修改或再分发本项目源码或内容时，必须保留原作者（**Bigcaibird**）署名、原始版权声明以及本仓库链接，并说明所做的修改。
- **禁止商业使用与获利（NonCommercial / NC）**：除商业使用和任何形式的获利外无限制；**严禁**将本项目源码、编译产物或衍生作品用于任何直接或间接的商业用途与营利行为（包括但不限于收费刷机/安装、付费社群/网盘售卖、捆绑硬件销售或商业产品集成）。
- **传染性强制开源（ShareAlike / SA）**：任何基于本项目源码或内容进行修改、融合或二次开发的衍生项目，**必须**以相同的 **CC BY-NC-SA 4.0** 协议完整公开源代码并遵循同等限制。

详见 [LICENSE](LICENSE) 全文。

---

## 免责声明（Disclaimer）

- 本项目为个人开源技术研究与学习交流作品，与领克汽车（Lynk & Co）、吉利汽车、亿咖通（ECARX）、ICCOA 联盟及各手机厂商无任何官方关联，亦未获得其授权或背书。
- 本项目按「现状（AS IS）」提供，不作任何明示或暗示的担保。车机应用安装、协议调试及系统适配存在潜在风险，使用本项目所产生的任何直接或间接后果（包括但不限于车机系统异常、数据丢失、保修影响及安全风险）均由使用者自行承担。
- **行车安全提示**：请严格遵守道路交通安全法规，切勿在驾驶车辆过程中进行配置、调试或分心观看屏幕；所有安装与设置操作均应在安全驻车状态下完成。
- 项目中涉及的第三方品牌名称、协议及接口权益归各自权利人所有，仅供个人学习与技术研究，严禁用于任何商业用途、侵权行为或违反法律法规的用途；如有权益或合规问题请联系作者处理。
