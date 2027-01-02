# Akuru (අකුරු)

An Android app that puts Sinhala captions on your videos, using your own free Gemini API key. Mixed Sinhala and English speech is written the way people write it, with English words in English letters.

- 57 ready-made looks, many of them with big movement, for vlogs, news, sad songs, sport and more, with 17 Sinhala fonts. You can save your own looks and add your own font files.
- Show 1 to 6 words at a time, and change colours, size, outline and animation.
- Drag the caption anywhere on the video. A TikTok overlay shows what TikTok's buttons would cover, and one tap fits all captions around them.
- Keep captions off faces: the phone finds the faces in the video, and you choose which ones stay free. Captions stay in one place, or move with the face. The pictures never leave the phone.
- Mark a part of the video, like a trailer at the top, where captions never go. Captions that are too tall for the free space become smaller.
- Try everything with a sample video before adding a key.
- Words appear when they are said. The phone finds each word in the sound itself.
- Important words stand out by themselves, and emojis can be switched on. Tap a word to change it.
- Sound effects that match the words, if you want them. Add your own anywhere, from 41 sounds or a file on your phone.
- Correct captions line by line, with Singlish typing. English words such as "video" stay English, and one tap switches a word.
- Show an English line under the Sinhala, written by Gemini. You can change it.
- Remove "um" and අහ් sounds from the captions with one tap.
- Words you correct are remembered on the phone, and new videos get them right.
- Projects are saved on the phone. Work goes on while you use other apps.
- Export at the original size, or smaller if you choose.

## Install

On your phone, [download the APK](https://github.com/Bhagyawijenayake/sinhala-caption-app/raw/main/download/sinhala-captions.apk) and open it. Android asks you to allow the install because the app does not come from the Play Store. It needs Android 10 or newer.

## How it works

1. **Listen:** Gemini writes down the speech in short timed lines, with Sinhala words in Sinhala letters and English words in English letters.
2. **Find the topic:** Gemini suggests what the video is about and which names and terms belong to it. You can edit both.
3. **Check and fix:** Gemini listens again with the topic in mind, corrects the lines and marks words it is unsure about.
4. **Add touches:** Gemini picks the important words, emojis and sounds that fit the text. If you switched on the English line, it also translates the captions. If this step fails, the captions are still there.
5. **Export:** the phone draws the captions on the video at the original size and frame rate, mixes in the sounds, and saves an MP4 to the gallery.

Only the sound, the text of the captions and the words you corrected are sent to Google. The video stays on the phone. On Gemini's free tier, Google may use what you send to improve its products. The app asks before the first time. Everything is in the [privacy policy](PRIVACY.md).

## Build

You need JDK 17 or newer and the Android SDK (platform 36).

```
./gradlew :core:test               # caption steps, no phone needed
./gradlew :app:connectedAndroidTest # sound, drawing and export, on a phone or emulator
./gradlew :app:assembleRelease
```

A release build is signed when `keystore.properties` exists in the project folder, with `file`, `alias` and `password`. The keystore is never committed.

To publish an update, raise `versionCode` and `versionName` in `app/build.gradle.kts`, run `./publish.sh "What is new"`, then commit and push `download/`. Installed apps offer the new version when they are opened.

### Google Play

```
./gradlew :app:bundlePlay   # app/build/outputs/bundle/play/app-play.aab
```

The `play` version is the same app without its own updater, because Google Play brings the updates. It is signed with the upload key in `upload.properties`, which is never committed either. Google Play has to sign the app with the key of the direct download, so that people can move from one to the other and keep their projects. Every upload needs a new `versionCode`.

## Gemini keys and limits

The app keeps up to three keys. A backup key is used only when the key before it stops working, never to get past a free limit. Finished parts of a video are saved on the phone, so they are not sent to Google again after an interruption.

## Fonts

All fonts are under the SIL Open Font License. Each licence is next to its font in [app/src/main/assets/fonts](app/src/main/assets/fonts).

- Sinhala: Noto Sans Sinhala, Noto Serif Sinhala, Google Sans, Gemunu Libre, Stick No Bills, Yaldevi, Hind Colombo, Abhaya Libre, Maname, and CCAnupama, CCOldPress, CCRustic, CCSellipi, Motta Type One, Sigiri and Theeru, which were built from the sources published by [Mooniak](https://github.com/mooniak).
- English letters for the fonts that have none: Montserrat, Anton, Poppins, Bangers, Caveat Brush and Abhaya Libre. These files and Google Sans are reduced to the letters the app needs.

## Sounds

The sound effects are from [SFX Kit](https://github.com/wyzowl/sfx-kit) by Wyzowl, released under CC0 (public domain). The licence is in [app/src/main/assets/sounds](app/src/main/assets/sounds).

Faces are found with [ML Kit](https://developers.google.com/ml-kit/vision/face-detection) by Google, which works on the phone itself. Google says ML Kit may send it technical data about how well it works, but not the pictures.
