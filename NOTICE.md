# NOTICE · 第三方项目与素材

本仓库（MIT）**只包含我们自己的代码**：Android 壳、桌面 HTML、打包脚本、文档。
以下项目与素材**未包含在仓库中**，请按各自许可自行获取：

| 名称 | 许可 | 说明 |
|---|---|---|
| [derekfuture/livebook](https://github.com/derekfuture/livebook) | CC BY-NC-SA 4.0 | 「活页课本」的 3D 教材页面。仓库**不含教材书页与 PDF**（版权归出版社）。构建后放 `assets/livebook/`。 |
| [Johnson-Durui/Companion-Space](https://github.com/Johnson-Durui/Companion-Space) | Apache-2.0（代码） | 「光的另一端」短片页，取自其 `docs/film/`；其素材注明 CC BY 3.0 / Pexels / Mixkit，以及 SalamanderGrandPiano、VSCO-2-CE 音源，分发前请逐项核对署名要求。 |
| [ChinaStudyFree](https://github.com/tanle-mtr/ChinaStudyFree) | MIT | 「聪聪学堂」独立 APK（仅作文档中提到的唤起目标，不随仓库分发）。 |
| 国家中小学智慧教育平台教材 PDF | 版权归出版社 | 用户自行导入，不随仓库分发。 |
| 豆包爱学（`com.aitutor.hippo`） | 字节跳动 | 第三方 App，本仓库不含其任何代码/资源；桌面只通过 deep link `snssdk520947://...` 与 Android 无障碍服务与之交互。请遵守其用户协议。 |

## 其他

- `android/studydesk.keystore` 是**示例签名**（口令 `desk1234`，写在 `build.sh` 里）。正式发布请替换为你自己的 keystore。
- 桌面 HTML 里的孩子名字（小宝 / 朵朵 / 小满）与头像是占位示例，不是真实信息。
- `desk/desk.html` 里的 `pin` 变量只是**浏览器预览的演示值**；真机 PIN 由壳里的 `ParentGate`（加盐 SHA-256）管，初始值在 `DeskActivity` 的 `DEFAULT_PIN` 常量里自改。
