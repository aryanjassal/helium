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
- JDK 17 or newer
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

## VS Code

Open the repository root in VS Code. On Linux/macOS, the checked-in workflows require
Python 3, Node.js/npm, the Android SDK, and a JDK. The script respects `JAVA_HOME`,
otherwise prefers Android Studio's bundled JDK at its standard installation path.
The Gradle daemon configuration currently requests Java 25.

- **Run and Debug**: select **Android: Build, install and run**, then press **F5**
  (or **Ctrl+F5**). This builds the debug APK, starts an emulator if needed, waits
  for boot, installs the APK while preserving app data, and restarts Helium.
- **Ctrl+Shift+B**: build the debug APK.
- **Terminal → Run Task**: choose **Android: Sync Gradle dependencies**,
  **Build debug APK**, **Build, install and run**, **Start emulator**, or **List emulators**.
  These actions also appear in the Run and Debug dropdown.

The launch entries use VS Code's built-in JavaScript Debug Terminal to invoke the
workflow; they do not attach a Kotlin/Java debugger to Android.
Sync configures Gradle and downloads debug compile/runtime dependencies. It does
not perform Android Studio's IDE model import or configure Kotlin language support.

The SDK is discovered from `ANDROID_HOME`, `ANDROID_SDK_ROOT`, `local.properties`,
or standard SDK directories. Create an AVD once in Android Studio's Device Manager.
With one running emulator, the script reuses it; with none running and one installed
AVD, it starts that AVD. If there are multiple choices, select one by setting
`HELIUM_AVD` in the task's `options.env` or the launch entry's `env`:

```json
{ "HELIUM_AVD": "Galaxy_S24_Ultra" }
```

You can also run the same commands in the terminal:

```bash
python3 scripts/android.py sync
python3 scripts/android.py build
python3 scripts/android.py avds
python3 scripts/android.py emulator --avd Galaxy_S24_Ultra
python3 scripts/android.py run --avd Galaxy_S24_Ultra
```

The build runs `npm ci` when renderer dependencies have not been installed by this
script or its package files change. Emulator boot has a 240-second timeout
(overridable with `--boot-timeout`); startup output is saved in `build/emulator.log`.
The emulator stays open after the workflow finishes. These workflows target
emulators; physical devices are not selected automatically.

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
./gradlew :app:testDebugUnitTest :app:assembleDebug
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

Reader pages occupy a continuous strip of lightweight cards. Nearby page contents
preload progressively (up to 32 pages on either side), with a 128-frame cache plus
in-flight renders. This avoids retaining every chapter iframe in large books.
Slider clicks ease out over 500 ms and can be retargeted during motion; destination
text has loading priority and empty cards may briefly appear along the route.

Overview flicks coast according to their release velocity, then settle to the nearest
page with a damped spring. Slider drags track the page strip live, including fractional
page positions, and spring onto the nearest page when released.
