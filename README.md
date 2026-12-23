# LivePerformer

Android 低延遲 MIDI 樂器與多軌循環錄製工具，使用原生 Oboe / FluidSynth 合成音訊；另有尚待完整驗證的 Windows 版本。

<img src="docs/images/android-performance.webp" alt="LivePerformer Android 演奏畫面" width="340">

## 下載

[Android 簽章 APK／Release](https://github.com/ChrisTorng/LivePerformer/releases)；選擇最新的 `-signed` 版本，直接覆蓋安裝。Windows 版本仍為預覽。

## 功能

- 外接 USB MIDI、多軌 MIDI 循環錄製、播放、靜音／獨奏、音軌排序、節拍器、TAP 與 Count-in。
- General MIDI、SF2／支援的 SF3 SoundFont、原生音訊輸出及裝置切換。音訊輸出追蹤系統時顯示目前裝置。
- 可設定音軌、音量、專案調性及 MIDI 裝置／通道／控制器路由。外接鍵盤最低力度預設 64/127，可按專案設定。
- 螢幕鋼琴鍵盤及 2–4 個八度的 MIDI 監看，音域會移動以顯示超出範圍的音符，放鍵後維持該範圍。
- MPK mini MKII：鼓組、Bass、控制 Pads、K1–K6 音軌音量、K7 相對速度（0.5–2×，中央 1×）、K8 主音量；節拍器用按鈕切換。有 PCM 錄音或待錄時鎖定相對速度。
- 具備專案更新、另存與最近使用、音軌範本、MIDI 與音訊診斷。

[MPK mini MKII 輸入設定](midi-profiles/akai-mpk-mini-mkii.input.json) 為 App 設定，不是 AKAI Editor 硬體設定；X=Pitch Bend、Y=CC1/CC11（CC11 可反轉）。

## 開發

使用 Android Studio、JDK 17+、Android SDK、NDK、CMake 及專案相容的 Gradle。執行 `bash tests/run_tests.sh` 進行原生及來源測試。

[Android CI](https://github.com/ChrisTorng/LivePerformer/actions/workflows/android.yml) 驗證建置、單元測試、Android 模擬器與簽章 APK；硬體延遲、音訊路由及實際演奏仍須實機確認。MIDI→callback 診斷不是實測按鍵至聲音延遲。

SoundFont 可匯入 [GeneralUser GS](https://github.com/mrbumpy409/GeneralUser-GS) 或 [Salamander Grand Piano](https://freepats.zenvoid.org/Piano/acoustic-grand-piano.html)，解壓需要足夠儲存空間。

## 授權

[MIT License](LICENSE)；[Oboe](https://github.com/google/oboe)、[FluidSynth](https://github.com/FluidSynth/fluidsynth) 及各 SoundFont 依各自授權。
