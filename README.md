# TmuxPeeker

**Lightweight, second-class remote Tmux client for Android**. It lets you check in on tmux sessions running on your Linux machine from your phone, over standard SSH via Tailscale. Your real work stays on your desktop; No app-specific host-side installation is required, so long as you're already using Tailscale for your networking.

The design philosophy is that you probably don't want to do a whole day's work from your phone, so let's not even try. Instead we want to be able to check in and make small inputs without any second-order disruptions to the session.

## The phone defers to the host

TmuxPeeker is deliberately a second-class citizen. The tmux session belongs to your desktop, and the app is built to look in on it without getting in the way.

### Safe

The app checks that the pane accepts bracketed paste or mouse input before sending either. Ordinary keys go to the pane as typed; the program decides what they do.

- **No replay.** Typing isn't queued while you're disconnected, and input whose outcome is unclear is never retried. After reconnecting, the app shows the same pane, and input meant for a pane that has closed is never sent to another.
- **No unsafe fallbacks.** Multiline drafts are sent as bracketed paste only when tmux reports the pane accepts it. Mouse clicks and scrolling are sent only when the program has turned on SGR mouse reporting. tmux checks this just before sending; otherwise nothing is sent and your draft stays where it was.
- **Draft or Direct.** In Draft mode, **Send** transfers your text without pressing **Enter**. In Direct mode, keys go straight to the pane as you type.

### Lightweight

- **Nothing on the host but SSH and tmux.** No companion service, relay or account. Connections use public-key SSH over Tailscale with a pinned host key.
- **Snapshots, not a terminal.** The app reads what tmux shows in each pane and renders it. It doesn't run a terminal emulator or keep a stream open.
- **Foreground only.** The app polls while it's open and stops when you leave. Nothing runs in the background.

### Deferring to the host

- **Your layout stays put.** The app doesn't attach as a tmux client, so it never resizes your windows. To read wide panes on the phone, pan or turn off wrapping.
- **Your settings stay put.** The app doesn't change tmux options or depend on anything in your desktop terminal.

### Tradeoffs

TmuxPeeker renders styled snapshots of what tmux displays, not a full terminal. By default it refreshes about every two seconds. Enable **Live refresh** in Pane options to use tmux events for faster updates in the focused pane, with polling as a fallback.

Full-screen programs can work well, but the snapshot doesn't include their internal scrollback. Swipe with two fingers to scroll inside programs that enable SGR mouse reporting.

## Build

Use JDK 17 and the Android SDK (`platforms;android-36`, `build-tools;35.0.0`). Set `ANDROID_HOME` to your SDK directory, then run:

```sh
./gradlew :app:assembleDebug
```

Install `app/build/outputs/apk/debug/app-debug.apk` on Android 8 or later, or download an APK from [GitHub Releases](../../releases) when available.

## Set up a host

1. Connect your phone to Tailscale. The host needs tmux and a standard SSH server.
2. In TmuxPeeker, open **Hosts → Add host** (or use the first-run form). Copy the app’s public key into `~/.ssh/authorized_keys` for the SSH user who owns your tmux sessions.
3. On the host, run `ssh-keygen -lf /etc/ssh/ssh_host_ecdsa_key.pub -E sha256`. Enter the verified `SHA256:…` fingerprint, the host’s Tailscale address or name, and the SSH user and port. Tap **Save and connect**.

## Use

Open a session, choose a window, and tap a pane. Swipe up from the bottom grip to draft input. **Send** types the draft into tmux; **Enter** is a separate remote key. Tap the live pane to open **Direct** and type straight into tmux.
