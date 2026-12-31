# Signing, Release & Distribution Guide

## Application ID Policy

- Production `applicationId`: `com.kaivylabs.kivitunerobd`
- Debug `applicationId`: `com.kaivylabs.kivitunerobd.debug`
- `versionCode`: monotonically increasing integer (`1` in `v0.1.0`, `2` in `v0.2.0`, `3` in `v0.2.1`, `4` in `v0.2.2`, `5` in `v0.2.3`, `6` in `v0.2.4`, `7` in `v0.2.5`, `8` in `v0.2.6`, `9` in `v0.2.7`, `10` in `v0.2.8`, `11` in `v0.2.9`, `12` in `v0.2.10`). Never reuse a published `versionCode`.

## Signing Configuration

Release signing credentials are never committed to Git. Provide them through environment variables locally or protected GitHub Actions secrets in CI:

- `ANDROID_KEYSTORE_BASE64`: base64-encoded contents of your `.jks` keystore file (GitHub Actions only)
- `KIVITUNEROBD_KEYSTORE_PATH`: path to `.jks` keystore file (for local release signing)
- `KIVITUNEROBD_KEYSTORE_PASSWORD`: keystore store password
- `KIVITUNEROBD_KEY_ALIAS`: key alias inside the `.jks`
- `KIVITUNEROBD_KEY_PASSWORD`: key entry password

### Creating an Upload / Release Keystore

```bash
keytool -genkeypair -v \
  -keystore kivitunerobd-release.jks \
  -alias kivitunerobd \
  -keyalg RSA -keysize 2048 \
  -validity 10000

base64 -w 0 kivitunerobd-release.jks
```

Store `kivitunerobd-release.jks` outside the git repository, and paste the base64 output + passwords into **Settings -> Secrets and variables -> Actions** on GitHub. The release workflow signs the R8-minified APK and AAB and removes the temporary keystore from the runner immediately after the build.

## Distribution Channels

1. **Google Play Store (Primary)**: Uses Android App Bundle (`bundleRelease`) and Play App Signing. Play Store manages updates for Play-installed builds.
2. **GitHub Releases (Direct APK)**: Uses signed `assembleRelease` APK paired with SHA-256 checksums and release notes. Never mix Play Store and direct APK signing keys silently.

## Key Backup & Recovery

Keep an encrypted offline backup of the upload keystore and key aliases in a password-protected vault outside this repository. If an upload key is lost, request an upload key reset through Google Play Console before publishing updates.
