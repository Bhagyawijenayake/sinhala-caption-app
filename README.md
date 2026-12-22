# Sinhala Captions

An Android app that adds Sinhala captions to a video, using your own free Gemini API key.

This is the first test version. It checks three things on a real phone: how accurate the captions are, how well they line up with the speech, and whether the exported video keeps the original quality.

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

## Fonts

Noto Sans Sinhala, under the [SIL Open Font License](app/src/main/assets/fonts/NotoSansSinhala-OFL.txt).
