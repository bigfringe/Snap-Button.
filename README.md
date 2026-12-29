# Snap Button

Android screenshot and screen recording utility for Android 10 and later. Package `com.snapbutton.app`. Version 1.1 (2).

## Capture

1. On first launch, Android asks for screen capture consent automatically. Cancel to review options first. Microphone audio is off by default.
2. For later sessions, tap Start Snap Button. Approve Android's screen capture prompt. Android 11+ normally grants overlay access during capture. If prompted for overlay settings, enable Snap Button and return. Setup continues automatically.
3. Tap the floating image for a PNG in Pictures/Screenshots. Hold it for 2.5 seconds to change its design. The video button hides both controls before recording. Reopen Snap Button or tap its Quick Settings tile to stop and save an MP4 in Movies/Snapshot.
4. Reopen the app to stop the session. Stop before changing audio settings. Enable the optional restart notification to request fresh consent after lock. Dismiss the notification to stay off. No recording restarts automatically.

## Release build

Use JDK 17, Gradle 8.11.1 and Android SDK 36. Run `gradle :app:testReleaseUnitTest :app:lintRelease :app:bundleRelease`. The APK workflow builds a debug APK for device tests. The release workflow checks an unsigned bundle. Neither publishes to a store.

For local signing, set SNAP_KEYSTORE to the absolute path of the authorised upload keystore outside this checkout and supply SNAP_STORE_PASSWORD, SNAP_KEY_ALIAS and SNAP_KEY_PASSWORD through the local environment. Keep credentials and signing material out of source control and CI logs. Run `gradle --no-daemon :app:bundleRelease` and check the signer with `keytool -printcert -jarfile app/build/outputs/bundle/release/app-release.aab` against the intended upload certificate.

## Before distribution

- Confirm package availability and version code in Play Console. Check the privacy policy, Data safety answers, microphone disclosure, overlay explanation and foreground service declarations against the installed build.
- Check the skippable camera intro with sound, all TEST buttons, rapid taps, one bark, notification denial and restart after locking. Verify manual Stop leaves no restart prompt.
- Test on a phone and a foldable. Check the launcher, tile, scrolling, rotation, fold transitions, overlay positioning, photo picker and long press.
- Deny each permission separately. Confirm cancellation leaves no capture running. Test screenshots without controls, silent and microphone recordings, low storage, stopping from Android, restarting and playing back saved files.
- Verify the signed bundle in internal testing before production.
