# 断电的一瞬间，谁的电流反向了？

成片为《自感.mp4》，旁白为中文云希，内嵌画面字幕并另附 UTF-8 SRT。恒阻灯仅模拟电功率，真实亮度还取决于灯丝温度。

## 复现

在已有视频工具的 Termux 环境运行。依赖 Python、Pillow、edge-tts、FFmpeg、Node、MathJax 和 rsvg-convert，中文字体取自 Android 系统。若没有共享的 MathJax 依赖，先运行 npm ci --prefix tex_tools。

- hydrogen.md 留存 agy Gemini 4 Hydrogen 原始草稿。最终口播以 author.py 及其导出的 narration.txt 为准。
- python author.py 导出最终稿。python tts.py 生成带时间戳的语音。
- python render.py preview 生成十章预览。
- python movie.py 逐章编码后合成。复用 build/partNN.mp4 缓存，修改内容后请先将现有 build 目录改名备份再重新生成。
- python verify.py 核对电路方程、能量守恒、帧率、音画时长及字幕条数，完整解码测试。

## 模型

参考方向均为 A 到 B。理想电感 1 H，线圈内阻 2 Ω，灯泡 6 Ω，电源 6 V。时间用秒。通电 i=3(1−exp(−2t))，灯电流为 1 A。断开电源后重新计时，闭合回路中 i=I₀exp(−8t)，灯电流为 −i。电感电压等于灯电压减去内阻压降。真开路不适用。

时间轴里的曲线可重复演示，定格画面用移动光点标示电流方向。进度条表示章节进度。
