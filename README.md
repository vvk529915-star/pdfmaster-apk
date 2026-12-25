# PDFMaster APK

Android WebView wrapper for **PDFMaster** (108 browser-powered PDF tools) with custom launcher icon, offline-bundled JS/CSS libraries, native file picker, direct **Downloads** saving, and ad compatibility — built automatically via **GitHub Actions**.

## Download the APK
- **Direct Release Download:** Go to the **Releases** tab → **PDFMaster APK (Latest)** → download `PDFMaster.apk`.
- **Actions Artifact:** Go to the **Actions** tab → latest **Build PDFMaster APK** run → download **PDFMaster-APK**.

## Project Layout
- `index.html` — Original uploaded PDFMaster HTML file (with your ad slot intact)
- `assets/index.html` — Android WebView build of PDFMaster (uses bundled local JS libraries + direct Blob download bridge + ad slot intact)
- `assets/vendor/` — Offline copies of Tailwind, Lucide, `pdf-lib`, `pdf.js`, `pdf.worker.js`, `JSZip`, `Mammoth`, `xlsx`, and `tesseract.js`
- `src/com/pdfmaster/app/MainActivity.java` — Native Android WebView host:
  - File upload picker (`onShowFileChooser`) supporting single & multi-file selection
  - Direct chunked `blob:` / `data:` downloads to **Downloads** (`MediaStore` on Android 10+, legacy storage on Android 7–9) with **Open / Share** prompt
  - Ad support: first-party & third-party cookies (`CookieManager.setAcceptThirdPartyCookies`), mobile Chrome user-agent cleanup, cookie flushing on pause, and external browser handling for `window.open` / `target="_blank"` ad clicks
- `res/` — Custom adaptive & legacy launcher icons (`mdpi`–`xxxhdpi`)
- `.github/workflows/build-apk.yml` — Automated GitHub Actions APK build & release workflow
- `build.sh` — Portable Android SDK build script (`aapt2` → `javac` → `d8` → `zipalign` → `apksigner`)

## Build Manually
If you have Android SDK (`build-tools;35.0.0`, `platforms;android-35`) and JDK installed:
```bash
export ANDROID_HOME=/path/to/android-sdk
./build.sh
```
