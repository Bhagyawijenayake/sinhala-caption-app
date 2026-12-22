# Akuru (අකුරු)

An Android app that puts Sinhala captions on your videos, using your own free Gemini API key. Mixed Sinhala and English speech is written the way people write it, with English words in English letters.

- 17 moving caption styles, including neon, with 9 Sinhala fonts. You can add your own font files.
- Show 1 to 6 words at a time, and change colours, size, outline and animation.
- Drag the caption anywhere on the video. A TikTok overlay shows what TikTok's buttons would cover.
- Correct captions line by line, with Singlish typing.
- Projects are saved on the phone. Work goes on while you use other apps.
- Export at the original size, or smaller if you choose.

## Install

On your phone, [download the APK](https://github.com/Bhagyawijenayake/sinhala-caption-app/raw/main/download/sinhala-captions.apk) and open it. Android asks you to allow the install because the app does not come from the Play Store. It needs Android 10 or newer.

## How it works

1. **Listen:** Gemini writes down the speech in short timed lines, with Sinhala words in Sinhala letters and English words in English letters.
2. **Find the topic:** Gemini suggests what the video is about and which names and terms belong to it. You can edit both.
3. **Check and fix:** Gemini listens again with the topic in mind, corrects the lines and marks words it is unsure about.
4. **Export:** the phone draws the captions on the video at the original size and frame rate, and saves an MP4 to the gallery.

Only the sound is sent to Google. The video stays on the phone. On Gemini's free tier, Google may use what you send to improve its products.

## Build

You need JDK 17 or newer and the Android SDK (platform 36).

```
./gradlew :core:test               # caption steps, no phone needed
./gradlew :app:connectedAndroidTest # sound, drawing and export, on a phone or emulator
./gradlew :app:assembleRelease
```

A release build is signed when `keystore.properties` exists in the project folder, with `file`, `alias` and `password`. The keystore is never committed.

To publish an update, raise `versionCode` and `versionName` in `app/build.gradle.kts`, run `./publish.sh "What is new"`, then commit and push `download/`. Installed apps offer the new version when they are opened.

## Fonts

All fonts are under the SIL Open Font License. Each licence is next to its font in [app/src/main/assets/fonts](app/src/main/assets/fonts): Noto Sans Sinhala, Noto Serif Sinhala, Google Sans (reduced to Latin and Sinhala letters), Gemunu Libre, Stick No Bills, Yaldevi, Hind Colombo, Abhaya Libre and Maname.
