# Sift

Compress videos, photos and PDFs offline on Android. Preview a smaller video with Ultra or compress a whole batch of photos or videos at once.

## [Download Sift 1.2 for Android (APK)](https://github.com/s-arifin/Sift/releases/download/v1.2/Sift-1.2.apk)

**Android 10 or newer** · **4.9 MB**

1. Tap the download link above on your phone or tablet.
2. Open `Sift-1.2.apk` from Downloads and tap **Install** or **Update**.
3. Tap **Open** to start using Sift.

If Android asks, allow your browser or file manager to install this APK. You can turn that permission off again after installation.

[Release notes](https://github.com/s-arifin/Sift/releases/tag/v1.2) · [Download source code (ZIP)](https://github.com/s-arifin/Sift/archive/refs/heads/main.zip) · [MIT License](LICENSE)

## Using Sift

### Ultra video compression in 1.2

Choose **Video**, select one clip or a batch, then tap **Ultra**. Start with **Auto** for everyday use or choose a 20, 30 or 50 MB target per video. Auto aims for approximately 43 MB with HEVC or 49 MB with H.264 for three minutes of 1920×1080 video at 30 fps with audio. Those figures are estimates for high-bitrate sources.

Tap **Preview Ultra** to encode up to five seconds of the selected clip with the same compression settings. The preview loops with playback muted. If you keep audio, the sample includes it in the size. The preview also estimates the full size from the sample. Changing scenes, camera movement and encoder behaviour can change the final result. For fast action or fine text, compare Auto and 50 MB. At very low bitrates, try 720p.

Ultra uses MP4, prefers hardware HEVC when available, and falls back to H.264. It caps the short edge at 1080 pixels and the frame rate at 30 fps. Smaller videos keep their aspect ratio and are never enlarged. Audio uses AAC at a requested 96 kbps. The planner accounts for each video's duration, input size, frame rate, resolution, codec, audio and container overhead. It requests constant bitrate when supported. The encoder may deviate from the request. Very long clips can exceed small targets to avoid extreme quality loss. Short clips can finish well below a target. Switch back to **Standard** for manual controls or frame rates above 30 fps.

### Batch compression in 1.1

Choose **Photo** or **Video** and select several files in the Android picker. If the first tap opens a single item, long-press the first file to start multi-select, tap the rest, then confirm. Photos and videos use separate batches.

**Review** lets you choose the file to preview or remove items. Select **Apply selection** to confirm. Set your quality, format, dimensions and destination once. Photos share a resize percentage. Standard videos share a resolution limit and bitrate. Ultra calculates a bitrate separately for each video. Sift shows the actual size for the photo being previewed or an estimated batch size for videos.

During export, Sift processes files in sequence. It keeps successful copies if you cancel or another file fails. The final screen compares the combined original size of successful files with their combined output size. Larger outputs reduce the net savings. Sift keeps the originals, so you need space for the new copies. Tap a result to open or share it. The latest batch summary appears above the recent files list.

### Formats and storage

- **Video** exports MP4. Sift starts at 1080p for larger clips and keeps smaller clips at their native resolution. Resolution follows the short edge, so portrait clips stay portrait. Set the codec and frame limit first. Changing either or the resolution recalculates the suggested video bitrate. Then fine-tune the bitrate or remove audio. H.264 is the compatibility choice. H.265 can achieve smaller files on supported devices.
- **Photo** compares the input and the encoded result. Drag the divider, or double-tap a detail to zoom. The preview is scaled to the display and the size readout comes from the full encoded file. JPEG and WebP have quality controls. Choose PNG and enable **Limit colors** for 2–256 palette entries. **Count RGB colors** counts distinct decoded RGB values, ignoring alpha. Sift skips the original count for images above its memory budget. Full-color PNG and WebP support transparency. JPEG and indexed PNG use white behind transparent pixels. Photo exports omit metadata.
- **Document** optimizes eligible embedded images in unlocked, unsigned PDFs. Text and vector content stay in the PDF. Some images are skipped, including JPEG 2000, masked or very large images. Sift skips the PDF copy if the result would be larger or the same size. Other file types are packed into a standard single-file ZIP. Previously compressed inputs might grow.
- **Settings** lets you choose a folder for future exports. Defaults are Movies/Sift, Pictures/Sift and Download/Sift. Recent exports stores up to 25 entries locally. Clearing history leaves the files in place.

Compression runs on the device. The app requests no internet permission. Android may offer cloud storage through the system file picker. Sift processes one input at a time. Allow space for a temporary copy and the saved file. Export can run in a foreground service. Killing the process interrupts the job.

## Build from source (optional)

Sift uses Kotlin and Jetpack Compose. To build it yourself, use the Android SDK with platform 36 and JDK 21. Open the project in Android Studio or set ANDROID_HOME and JAVA_HOME and run the wrapper.

```powershell
.\gradlew.bat assembleRelease
.\gradlew.bat lintDebug
```

The minified APK is in `app/build/outputs/apk/release/`. The release variant disables debugging and uses the build machine’s local Android debug signing key. A build signed with another key cannot update the existing GitHub APK in place. For your own distribution, configure a dedicated release keystore and keep it private.

## License

Sift’s original code and documentation are available under the [MIT License](LICENSE). You can use, modify, redistribute and sell them, including in commercial products. Keep the copyright and license notice with copies or substantial portions of the software.

Third-party components, including [AndroidX](https://github.com/androidx/androidx), [Media3](https://github.com/androidx/media), [PDFBox-Android](https://github.com/TomRoush/PdfBox-Android) and the [Gradle wrapper](https://github.com/gradle/gradle), retain their own licenses.

## Device checks

The debug variant uses the separate package `dev.sift.mobile.qa`. Ultra tests check the bitrate calculations for different targets, portrait dimensions, audio settings and codecs. For the optional Ultra video and editor tests, place a 9-second 2560×1600 MP4 with audio named `ultra.mp4` and a three-minute version named `long.mp4` in the debug app’s `no_backup` directory.

Run `gradlew.bat connectedDebugAndroidTest` on a test device. Photo, ZIP and PDF checks generate their own inputs. Video and gallery tests need a ten-second 3840×2160 video with audio in the debug app’s cache. The workflow test creates and removes its own gallery files. For the optional test clip, use the following commands before running the tests.

```powershell
.\gradlew.bat installDebug
ffmpeg -f lavfi -i "testsrc2=size=3840x2160:rate=30" -f lavfi -i "sine=frequency=440:sample_rate=48000" -t 10 -c:v libx264 -threads 6 -preset veryfast -crf 18 -maxrate 40M -bufsize 40M -pix_fmt yuv420p -c:a aac -movflags +faststart test4k.mp4
adb push test4k.mp4 /data/local/tmp/sift-bench-4k.mp4
ffmpeg -i test4k.mp4 -t 3 -vf scale=640:360 -c:v libx264 -preset ultrafast -crf 13 -c:a copy small.mp4
adb push small.mp4 /data/local/tmp/sift-small.mp4
adb shell "run-as dev.sift.mobile.qa sh -c 'mkdir -p cache && cat /data/local/tmp/sift-bench-4k.mp4 > cache/test4k.mp4 && cat /data/local/tmp/sift-small.mp4 > cache/small.mp4'"
```

On the connected M2012K11AG running Android 13, the debug engine converted this 41.35 MB test pattern to 1920×1080 in 3.87 seconds with the Qualcomm AVC encoder. The output retained audio and all 300 frames and measured 9.29 MB. The HEVC test used a lower bitrate with audio disabled and yielded 7.61 MB in 3.27 seconds. These times cover encoding, excluding the final file copy. Both outputs scored about 0.968 SSIM against a Lanczos downscale of the source aligned by frame. These measurements describe the synthetic clip only. Downscaling and lossy coding discard detail. Real results depend on motion, input codec, heat and hardware.

The Android instrumented tests also checked JPEG, WebP, indexed PNG, byte-for-byte ZIP extraction, PDF image resizing and gallery save/reopen. Custom folder providers and HDR sources were not individually tested.

For 1.2, a three-minute synthetic 2560×1600 test pattern was encoded on the Android emulator using software H.264. With the 30 MB target, the encoder produced a 46.5 MB file from 347.3 MB. The output kept the 16∶10 aspect ratio at 1728×1080 and contained 5,390 video frames and AAC audio. The emulator cleared the original cache path during this run. The completed file was recovered from the active encoder and decoded in full with FFmpeg. The updated app now stages exports in private non-cache storage. A separate nine-second gallery export with the fix reduced 17.4 MB to 2.53 MB on Auto. The preview, mode switch, size calculations and update from 1.1 were checked in the emulator. These tests do not measure Ultra performance on the phone.
