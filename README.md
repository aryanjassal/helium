# Helium

Helium is an in-development, local-first EPUB reader for Android. The project currently includes a
Compose library interface, EPUB selection through Android's document picker, metadata and cover
extraction with `epub-ts`, and local catalog storage with Room.

The reader, statistics, and settings experiences are still under development.

## Requirements

- Android Studio with the Android SDK configured
- Android SDK Platform 37
- JDK 17 or newer
- Node.js 20.19 or newer (Node.js 22.12 or newer is recommended)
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

## Local checks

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
2. Select the plus icon in the search bar.
3. Choose one or more `.epub` files from Android's document picker.
4. Confirm that each book appears with its embedded title, author and cover where available.

Helium currently keeps references to user-owned documents through Android's Storage Access
Framework. Do not move or delete a selected file if you want the app to continue accessing it.

## Project layout

- `app/src/main/java/com/elementite/helium/data` - repository and model mapping
- `app/src/main/java/com/elementite/helium/data/local` - Room database entities and DAOs
- `app/src/main/java/com/elementite/helium/data/importer` - document inspection and WebView bridge
- `app/src/main/java/com/elementite/helium/ui` - Compose screens and view models
- `app/epub-renderer` - TypeScript bridge around `@likecoin/epub-ts`

The Android build runs the renderer's Vite build automatically and packages its output in the app's
assets.
