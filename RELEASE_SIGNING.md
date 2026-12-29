# Production Release Signing Guide

Never commit `.jks` / `.keystore` files or passwords into Git! Offline Ai's GitHub Actions workflow already supports signed production APKs automatically via GitHub Secrets.

## 1. Generate a Release Keystore (one time, on your PC)
```bash
keytool -genkeypair -v -storetype PKCS12 \
  -keystore offline-ai-release.jks \
  -alias offlineai \
  -keyalg RSA -keysize 2048 -validity 10000
```
Back up `offline-ai-release.jks` somewhere safe — you need the exact same keystore for every future update.

## 2. Base64-encode the Keystore
```bash
base64 -w 0 offline-ai-release.jks > keystore.b64
```

## 3. Add 4 GitHub Repository Secrets
In GitHub → **Settings → Secrets and variables → Actions → New repository secret**:
- `RELEASE_KEYSTORE_BASE64`: contents of `keystore.b64`
- `RELEASE_KEYSTORE_PASSWORD`: your keystore password
- `KEY_ALIAS`: `offlineai`
- `KEY_PASSWORD`: your key password

Delete `keystore.b64` after adding the secrets.

## 4. Publish a Signed GitHub Release
```bash
git tag v2.11.0
git push origin v2.11.0
```
GitHub Actions automatically runs unit tests, builds signed split APKs (`arm64-v8a`, `armeabi-v7a`, and `universal`), and publishes them to **GitHub Releases** for the in-app **Check Updates** button.
