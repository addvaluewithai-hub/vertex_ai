# عصّارة (Assara)

An Android app that shrinks photos and videos as soon as they are shot, then deletes the original.
It runs in the background and can also work through the existing library. The interface is in
Egyptian Arabic. The app has no internet permission, so nothing leaves the phone.

It is separate from the media factory in the rest of this repository and shares no code with it.

## What it does to a file

| | Default ("متوسطة") | "أوضح" | "أصغر حجم" |
| --- | --- | --- | --- |
| Video | 720p, 1.9 Mbps | 1080p, 4 Mbps | 540p, 0.95 Mbps |
| Photo | 5 MP, JPEG 78 | 8 MP, JPEG 82 | 3.1 MP, JPEG 72 |

Video is HEVC when the phone has a hardware encoder for it, otherwise H.264 at 1.6 times the bitrate.
50 and 60 fps become 25 and 30. Sound is copied as it is. The date, the place and the file name are kept.

These are left alone: files that are already light, slow motion, 360° photos, images with
transparency, RAW and GIF. Motion photos are left alone too, unless the setting for them is on.
HDR becomes SDR.

## How the original is protected

`core/SafeSwap.kt` is the only code that removes a user's file, and it runs last:

1. The small copy is written next to the original under a hidden name.
2. It is opened again and checked: same length, sound still there, and frames from the start,
   middle and end that look like the original's.
3. It has to be at least 20% smaller, or it is thrown away.
4. It is flushed to disk and renamed over the original in one step.

If any step fails the original stays. After a crash or a flat battery, the next start clears
half-written copies and restores hidden originals, even if the app was reinstalled.

A file that fails for a passing reason, such as the encoder crashing, is tried up to three times with a
pause in between, then left as it is.

## How it stays awake

- `work/SqueezeService.kt`: a foreground service that listens for new media.
- `work/WakeUps.kt`: a system job that fires when media is added and every three hours, plus a
  start at boot. These bring the service back if the phone's battery manager kills it.
- `work/Conditions.kt`: work waits while the camera is open, the phone is hot or the battery is low.

## Build

Needs JDK 17 or newer, Gradle 9.6 and Android SDK 37.2.

```sh
echo "sdk.dir=/path/to/android-sdk" > local.properties
gradle :app:testDebugUnitTest
gradle :app:assembleRelease
```

A release build is signed only if `keystore.properties` (`storeFile`, `storePassword`, `keyAlias`,
`keyPassword`) sits next to `settings.gradle.kts`. It is ignored by git. Android installs an update
over the old version only when both have the same key.

The app is meant to be installed directly. Google Play limits `MANAGE_EXTERNAL_STORAGE` to a few
kinds of app.

The font is [Baloo Bhaijaan 2](https://fonts.google.com/specimen/Baloo+Bhaijaan+2), SIL Open Font License.
