# Scale Sync for Android

A small app that copies new weighings from Xiaomi Home to Mi Fitness. It does the same as this config of the command line version, but only when you press **Sync**:

```yaml
sync:
  from: xiaomihome {username} {password} de yunmai.scales.ms104
  to: mifitness {username} {password} de
  incremental: true
```

- If Xiaomi asks for a verification code, the app shows a box for the code from the email.
- Each sync starts at the last one, minus two days for late data. The first sync starts at the newest weighing already copied to Mi Fitness (minus two days), or seven days ago if there is none.
- Weighings that Mi Fitness already has at the same time are skipped.
- The login is saved encrypted on the phone. The password itself is not saved, only the hash that Xiaomi's login needs.

## Build

Needs JDK 17+, Gradle 8.13+ and the Android SDK.

```
gradle :app:testReleaseUnitTest   # tests, with a simulated Xiaomi server
gradle :app:assembleDebug
```

For a release build, set `SCALESYNC_KEYSTORE` (path, key alias `scalesync`) and `SCALESYNC_KEYSTORE_PASSWORD`, then run `gradle :app:assembleRelease`.
