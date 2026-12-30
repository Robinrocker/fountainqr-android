# 08_FountainQR 接口契约（Rust LT 喷泉码引擎 ↔ Kotlin/Compose 气隙动态二维码前端）

本项目是「手机软件 Rust 重写实验」第 8 站：**气隙动态二维码喷泉码传文件（FountainQR）**，不靠网络、不靠蓝牙、不靠声音——纯靠 Rust 喷泉码（Luby Transform / XOR 纠错分片 + BLAKE3/CRC32 完整性校验）将任意文本或小文件编码成源源不断的动态二维码液滴流，另一台手机用相机连续扫码，**哪怕漏扫、乱序、遮挡任意帧，只要凑够足够液滴就能通过信念传播（Belief Propagation）自动还原完整数据**！

## 目录分工
- 后端（Codex / Rust）：`rust-core/`（纯 Rust LT 喷泉码编码器 + 信念传播流式解码器 + 二维码点阵生成 `qrcode` crate + 丢帧仿真自检 + JNI 导出 `libfountainqr_core.so`）
- 前端（Claude / Android Compose）：`android-app/`（Jetpack Compose 科幻气隙传输终端 UI + 高帧率动态二维码发射屏 + CameraX/MLKit 或内置相机实时扫码接收 + 丢帧模拟实验室 + JNI 桥接）

## 包名与 JNI 桥接类
- Android 包名：`local.fountainqr`
- Native 桥接单例：`local.fountainqr.nativebridge.FountainQrNative`
- 加载库名：`System.loadLibrary("fountainqr_core")`

## 液滴文本协议（单帧二维码字符串格式，纯 ASCII 兼容任何 QR 扫描器）
每帧二维码承载一个紧凑 ASCII 液滴字符串（前缀 `FQ1:`）：
`FQ1:<sessionHex4>:<totalBytes>:<blockSize>:<blockCount>:<seedHex8>:<crc32Hex8>:<base64Payload>`
- `sessionHex4`：4 位十六进制会话 ID（区分不同次传输，切换新文件自动重开）
- `totalBytes`：原始数据总字节数（1 .. 262144）
- `blockSize`：每源块字节数（默认 64–200 字节，便于手机摄像头高速识别）
- `blockCount`：源块总数 `K`
- `seedHex8`：8 位十六进制确定性 PRNG 种子（基于该种子按 Robust Soliton 分布确定度 `d` 与参与 XOR 的源块索引集合，接收端用同一算法 100% 复现索引集合，无需传输索引表！）
- `crc32Hex8`：原始完整数据的 CRC-32 校验和（解码还原后必核对 100% 一致）
- `base64Payload`：标准无填充 URL-safe Base64 编码的 XOR 液滴字节

## JNI 方法签名（双方严格对齐）

```kotlin
package local.fountainqr.nativebridge

object FountainQrNative {
    /**
     * 初始化一次新的喷泉码发射会话（将任意字节数组分块并生成 sessionId）。
     * @param data      待发送原始字节（如 UTF-8 文本或文件内容，建议 <= 256KB）
     * @param blockSize 每块字节数（建议 64..180，默认 96）
     * @return JSON 会话信息：
     * {
     *   "ok": true,
     *   "sessionId": "A3F1",
     *   "totalBytes": 512,
     *   "blockSize": 96,
     *   "blockCount": 6,
     *   "crc32Hex": "1A2B3C4D"
     * }
     */
    external fun startEncodeSession(data: ByteArray, blockSize: Int): String

    /**
     * 生成当前会话的第 seqIndex 个喷泉码液滴字符串（seqIndex 0..K-1 可先发系统单块加速无损场景，
     * 之后 seqIndex >= K 源源不断生成 Robust Soliton 随机 XOR 校验液滴，任意丢帧都能补齐！）。
     * @return 液滴 ASCII 字符串（FQ1:...）；无活跃会话返回 ""
     */
    external fun nextDroplet(seqIndex: Int): String

    /**
     * 直接用 Rust 生成指定液滴字符串的二维码黑白点阵（避免前端引入重型 QR 编码库，毫秒级出图！）。
     * @return IntArray：
     *   [0] = moduleWidth (二维码边长模块数 N，如 37)
     *   [1 .. N*N] = 按行展开的 0(白) / 1(黑) 模块值；失败返回空 IntArray(0)
     */
    external fun renderQrMatrix(content: String): IntArray

    /**
     * 向 Rust 内部流式 LT 信念传播解码器喂入一个扫到的液滴字符串。
     * @return JSON 解码进度：
     * {
     *   "ok": true,
     *   "accepted": true,        // 是否是合法 FQ1 液滴
     *   "sessionId": "A3F1",
     *   "blockCount": 6,
     *   "solvedCount": 4,        // 已解出的源块数
     *   "dropletsReceived": 5,   // 累计收到液滴数
     *   "complete": false,       // 是否已全部还原并通过 CRC-32 校验
     *   "crcValid": false,
     *   "solvedMaskHex": "2D",   // 可选或用 solvedIndices 数组，见下方
     *   "solvedBlocks": [0, 1, 3, 5],
     *   "error": ""
     * }
     */
    external fun feedDroplet(dropletText: String): String

    /**
     * 当 feedDroplet 返回 complete=true 后，取出完整还原的原始字节数组；未完成返回空数组。
     */
    external fun takeDecodedBytes(): ByteArray

    /**
     * 重置解码器状态。
     */
    external fun resetDecoder()

    /**
     * 单机丢帧压力仿真：在 Rust 内部把 data 编码成液滴流，按 dropRate（0.0..0.7，如 0.4 表示随机丢弃 40% 的帧！）
     * 模拟摄像头漏扫，统计需要发射多少帧才 100% 无损还原并通过 CRC-32。
     * @return JSON：
     * {
     *   "ok": true,
     *   "blockCount": 12,
     *   "sentDroplets": 25,
     *   "droppedDroplets": 10,
     *   "receivedDroplets": 15,
     *   "overheadPct": 25.0,
     *   "crcMatched": true,
     *   "elapsedMs": 1.8
     * }
     */
    external fun simulateDropTest(data: ByteArray, blockSize: Int, dropRate: Float): String
}
```

## 约束与验收标准
1. 纯离线运行，零网络依赖；`rust-core` 使用 `Mutex` 保护编解码器全局状态，所有畸形液滴/空数据/越界参数安全处理零 panic。
2. `rust-core` 通过 `cargo test`（覆盖 0%/30%/50% 随机丢帧下 LT 喷泉码 100% 无损还原 + CRC-32 校验、乱序接收、纯随机高次液滴信念传播消元、`renderQrMatrix` 输出合法方阵），并使用本机 NDK `$ANDROID_NDK_HOME` 直接编出 `rust-core/dist/arm64-v8a/libfountainqr_core.so`。
3. `android-app` 从 `../rust-core/dist/arm64-v8a/` 直接加载 `.so`，缺库降级显示 `Demo Mode`，有库显示 `Native LT-QR`；
   - **Tab 1 发射端（Air-Gap TX）**：大尺寸纯白静音区高对比动态二维码 Canvas（支持调节帧率 2–12 FPS、块大小、暂停/继续、实时帧号 `#014` 跳动），支持输入任意长文本或选本地小文件发送！
   - **Tab 2 接收端（Air-Gap RX）**：支持粘贴/导入液滴流或接入 Android 相机（CameraX + ZXing/内置扫描，若离线无 MLKit 依赖可采用纯开源 `com.google.zxing:core` + CameraX ImageAnalysis 实现 100% 离线真机扫码！）+ 实时分块拼图进度矩阵（每个源块用小方块点亮，像 BT 下载一样酷炫！）。
   - **Tab 3 丢帧实验室（Drop Lab）**：拖动丢帧率滑块（0%–60%）一键跑 Rust `simulateDropTest`，实时演示“即使丢掉一半二维码帧，喷泉码依然 100% 还原”！
4. 宿主机编译目标：`minSdk = 29`，`targetSdk = 35`，`arm64-v8a`，安装至Android arm64 真机实测。
