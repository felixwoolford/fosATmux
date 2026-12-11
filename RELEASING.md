# Releasing fosATmux

[`version.properties`](version.properties) contains the Android version label (`versionName`) and update number (`versionCode`). Increase `versionCode` for every public APK update. Update [`CHANGELOG.md`](CHANGELOG.md) and commit the release source before tagging it `v<versionName>` (for example, `v0.1.0`). Tag only the commit used to build the APK.

## Build and sign

Use the toolchain in the [README](README.md). Create a dedicated release keystore once with Android Studio or `keytool`. Keep it and its passwords out of the repo and back it up securely. Sign every public update with the same key; a release APK cannot update a debug APK signed with a different key.

From the release commit, build, align, and sign the APK. Replace the example keystore path and alias with your own. Let `apksigner` prompt for passwords.

```sh
./gradlew :app:testDebugUnitTest :app:assembleRelease

version=$(awk -F= '$1 == "versionName" {print $2}' version.properties)
tools="$ANDROID_HOME/build-tools/35.0.0"
out=app/build/outputs/apk/release
apk="$out/fosATmux-$version.apk"

"$tools/zipalign" -P 16 -f 4 "$out/app-release-unsigned.apk" "$out/app-release-aligned.apk"
"$tools/apksigner" sign --ks "$HOME/fosatmux-release.jks" --ks-key-alias fosatmux \
  --out "$apk" "$out/app-release-aligned.apk"
"$tools/apksigner" verify --print-certs "$apk"
"$tools/aapt2" dump badging "$apk" | grep '^package:'
```

## Publish

Before the first public release, add the project's license and review the source and Git history for private data. With the tested release commit checked out, create the tag with `git tag -a "v$version" -m "fosATmux $version"`, then push the commit and tag to your public repository. [Draft a GitHub Release](https://docs.github.com/en/repositories/releasing-projects-on-github/managing-releases-in-a-repository) for the tag, attach `fosATmux-<version>.apk` as a release asset, and publish when ready. The APK stays in ignored build output locally and on the release page, not in Git.
