# fosATmux

**Free and Open Source Android Tmux** lets you browse and interact with remote tmux sessions over standard SSH on Tailscale. The goal is a solid tmux client and a framework you can adapt to the way you work with panes.

## Build

Use JDK 17 and the Android SDK (`platforms;android-36`, `build-tools;35.0.0`). Set `ANDROID_HOME` to your SDK directory, then run:

```sh
./gradlew :app:assembleDebug
```

Install `app/build/outputs/apk/debug/app-debug.apk` on Android 8 or later, or download an APK from [GitHub Releases](../../releases) when available.

## Set up a host

1. Connect your phone to Tailscale. The host needs tmux and a standard SSH server.
2. In fosATmux, open **Hosts → Add host** (or use the first-run form). Copy the app’s public key into `~/.ssh/authorized_keys` for the SSH user who owns your tmux sessions.
3. On the host, run `ssh-keygen -lf /etc/ssh/ssh_host_ecdsa_key.pub -E sha256`. Enter the verified `SHA256:…` fingerprint, the host’s Tailscale address or name, and the SSH user and port. Tap **Save and connect**.

## Use

Open a session, choose a window, and tap a pane. Swipe up from the bottom grip to draft input. **Send** types the draft into tmux; **Enter** is a separate remote key. Tap the live pane to open **Direct** and type straight into tmux.
