# Helium

Helium is an in-development, local-first EPUB reader for Android. The project currently includes a
Compose library interface, EPUB selection through Android's document picker, metadata and cover
extraction with `epub-ts`, and local catalog storage with Room.

The reader, statistics, and settings experiences are still under development.

<p align="center">
  <img src="assets/image1.jpg" alt="Helium Home screen showing Continue reading progress and New additions" width="240">
  <br>
  <em>Pick up a book from Continue reading or browse new additions.</em>
</p>

## Requirements

- Android Studio with the Android SDK configured
- Android SDK Platform 37
- JDK 25 for the Gradle daemon (selected by `gradle/gradle-daemon-jvm.properties`)
- Node.js 22.18+ on the 22.x line, or Node.js 24.11+ (required by the renderer lint tooling)
- An Android device or emulator running Android 8.0 (API 26) or newer

Android Studio normally creates `local.properties` with the SDK path when the project is opened.

## Build and run

Install the TypeScript renderer dependencies first:

```bash
cd app/epub-renderer
npm ci
cd ../..
```

Then open the repository root in Android Studio, allow Gradle to sync, select the `app`
configuration and run it on a connected device or emulator.

The command-line equivalent for building a debug APK is:

```bash
./gradlew :app:assembleDebug
```

The APK is written to:

```text
app/build/outputs/apk/debug/app-debug.apk
```

With Android Debug Bridge available and a device connected, install it with:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Device and emulator testing

Use the `Galaxy_S24_Ultra` AVD for automated tests and visual checks. Keep the
physical phone for installing builds and manual testing. List targets each session;
wireless debugging IP addresses and ports can change:

```bash
adb devices -l
emulator -list-avds
emulator -avd Galaxy_S24_Ultra
```

If `adb` or `emulator` is not on your PATH, add your Android SDK's `platform-tools`
and `emulator` directories. Set `sdk.dir` in `local.properties` to the SDK directory.
Create the AVD through Android Studio's Device Manager if it is not listed.
The AVD name describes the profile; its system image is a standard Android image,
so Samsung-specific behavior still needs manual checking on the phone.

Run instrumentation on the emulator's serial from `adb devices`, selecting just one
target when the phone is also connected:

```bash
ANDROID_SERIAL=emulator-5554 ./gradlew :app:connectedDebugAndroidTest
adb -s emulator-5554 exec-out screencap -p > build/emulator.png
```

To reinstall on the phone, substitute its current serial from `adb devices` below.
`-r` preserves the existing library, reading positions, and preferences:

```bash
adb -s PHONE_SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
```

Keep the target unlocked and Helium in the foreground during manual UI checks.
No persistent phone IP address or port is configured in the repository.

## Local checks

Renderer conventions are enforced by ESLint before every renderer build. Run
`npm run lint --prefix app/epub-renderer` to check or
`npm run lint:fix --prefix app/epub-renderer` to apply supported fixes.
See [renderer conventions](app/epub-renderer/tooling/README.md) for visibility,
nested function, quote, and type-import rules.

Check the EPUB renderer independently:

```bash
cd app/epub-renderer
npm run typecheck
npm run build
```

Compile the Android sources and renderer together:

```bash
./gradlew :app:compileDebugKotlin
```

Build and run the existing local checks:

```bash
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

## Trying EPUB import

1. Open the **Library** tab.
2. Tap the floating plus button.
3. Choose one or more `.epub` files from Android's document picker.
4. Confirm that each book appears with its embedded title, author and cover where available.

Helium currently keeps references to user-owned documents through Android's Storage Access
Framework. Do not move or delete a selected file if you want the app to continue accessing it.

<table>
  <tr>
    <th>All books</th>
    <th>Series</th>
  </tr>
  <tr>
    <td><img src="assets/image2.jpg" alt="Library book list with covers, authors, sorting, layout, and status filter controls" height="440"></td>
    <td><img src="assets/image3.jpg" alt="Library Series tab showing a Sherlock Holmes collection containing five books" height="440"></td>
  </tr>
  <tr>
    <td>Browse books by title and author, with sorting and status filters.</td>
    <td>Browse series grouped together in the library.</td>
  </tr>
</table>

## Project layout

- `app/src/main/java/com/elementite/helium/data` - repository and model mapping
- `app/src/main/java/com/elementite/helium/data/local` - Room database entities and DAOs
- `app/src/main/java/com/elementite/helium/data/importer` - document inspection and WebView bridge
- `app/src/main/java/com/elementite/helium/ui` - Compose screens and view models
- `app/epub-renderer` - TypeScript bridge around `@likecoin/epub-ts`

The Android build runs the renderer's Vite build automatically and packages its output in the app's
assets.

## Reader controls

Tap the center of a page to show the page overview and toolbar. The bottom slider
seeks by actual screen page; totals are recalculated for reading typography and
viewport changes. While counting, the slider is disabled. Aa opens appearance
settings and the Slide animation tab. Appearance and brightness preferences are saved globally in `user_preferences` and loaded
before every book opens, including after restarting the app. Search, book navigation,
and the visual settings overflow menu are placeholders.

<table>
  <tr>
    <th>Page overview</th>
    <th>Appearance</th>
  </tr>
  <tr>
    <td><img src="assets/image5.jpg" alt="Reader page overview with adjacent page previews and a position slider showing page 68 of 212" height="440"></td>
    <td><img src="assets/image4.jpg" alt="Reader appearance settings for font family, font size, line spacing, alignment, theme, and brightness" height="440"></td>
  </tr>
  <tr>
    <td>Preview nearby pages and use the slider to move through the book.</td>
    <td>Adjust typography, reading theme, and brightness from the Aa menu.</td>
  </tr>
</table>

The browser suite uses Playwright with real Chromium layout and isolated test fixtures:

```bash
cd app/epub-renderer
npx playwright install chromium  # Once, or supply CHROME_BIN for an installed browser.
npm test
```

For an existing browser: `CHROME_BIN=/path/to/chromium npm test`.
See [test structure and writing guidelines](app/epub-renderer/tests/README.md) for
individual suites, debugging, coverage boundaries, and test conventions.

The visible reader uses native bitmap pages. Two offscreen WebViews lay out EPUB
content and stage only requested snapshots; they do not maintain a browser page
carousel or preload an independent neighborhood of iframes. Android owns the
previous/current/next reading pages and a bounded overview cache.

Reading snapshots use full-resolution `ARGB_8888`. Overview snapshots use half
resolution, capped at 1024 px, with `RGB_565`. Overview rendering pauses during
motion and resumes after settlement. Activating a preview promotes it to reading
quality while preserving its stable EPUB location. Fonts, images, typography,
and viewport changes are resolved before bitmap publication.
