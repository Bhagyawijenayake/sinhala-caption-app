# Akuru privacy policy

Last changed: 1 January 2027

Akuru is an Android app (`app.sinhalacaptions`) that puts Sinhala captions on your videos. It is made by [Bhagyawijenayake](https://github.com/Bhagyawijenayake) on GitHub. This page says what happens to your information when you use it.

## In short

- Your videos stay on your phone. The app never sends the picture anywhere.
- To write captions, the app sends the **sound** of your video and some **text** to Google's AI, Gemini. It asks you before the first time.
- The maker of the app receives nothing. Akuru has no accounts, no ads and no server of its own.

## What goes to Google Gemini

Only when you ask for captions, corrections, an English line, emojis or matching sounds, the app sends this to the Gemini API, with the Gemini key that you added:

- the sound of the video you chose, which can include your voice and other people's voices
- the text of your captions
- what you wrote about the video, and its topic, names and special words
- words you corrected before, so that Google gets them right

Your Gemini key goes with each request, so that Google knows whose free limit to use. Google handles what it receives under the [Gemini API terms](https://ai.google.dev/gemini-api/terms) and the [Google privacy policy](https://policies.google.com/privacy). With a free key, Google may use what you send and the answers to improve its products, and people may read or hear them. Do not use videos with private or sensitive talk.

If you don't agree, nothing is sent, and you can still try the looks with the sample video.

## What goes to Google about finding faces

If you choose "Keep captions off faces", your phone looks for faces in the video by itself, with a part made by Google called ML Kit. It only finds where a face is. It does not recognise who it is. The pictures and the faces are not sent.

ML Kit does send Google some technical information to measure how well it works: the phone's maker, model and Android version, the app's name and version, an identifier for this installation, speed, settings and error codes. [Google lists it here](https://developers.google.com/ml-kit/android-data-disclosure).

## Updates

The version from Google Play gets its updates from Google Play. The version downloaded from GitHub asks GitHub whether there is a newer version. GitHub then sees your internet address, as with any visit to a website.

## What stays on your phone

Your projects, captions, looks, corrections, own fonts and sounds, and your Gemini keys are kept in the app's private storage, where other apps can't read them. They are not part of Android's backup. Videos you export are saved in your gallery.

## How long it is kept, and how to delete it

- **On your phone:** until you delete it. You can delete projects, corrections and keys in the app. Removing the app deletes all of them. Exported videos stay in your gallery until you delete them there.
- **At Google:** Google decides how long it keeps what it received. You can delete your key in [Google AI Studio](https://aistudio.google.com/apikey), and manage your Google account at [myaccount.google.com](https://myaccount.google.com).
- **With the maker of the app:** nothing is kept, so there is nothing to delete.

## Security

Everything the app sends goes over an encrypted connection (HTTPS).

## Age

Akuru is for people aged 18 or older, because Google allows Gemini keys only from that age.

## Changes

If the app starts to handle information differently, this page changes first, with a new date at the top.

## Questions

Ask on the [project's page](https://github.com/Bhagyawijenayake/sinhala-caption-app/issues). Everyone can read what you write there, so leave out private details. If you have the app from Google Play, you can also use the email address shown on its Play Store page.
