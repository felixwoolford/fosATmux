# Android development

This checkout's headless container has a local toolchain in the ignored `.local/` directory. From the repository root:

```bash
source .local/env.sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Elsewhere, use JDK 17, the checked-in Gradle wrapper, and the [Android SDK command-line tools](https://developer.android.com/studio#command-tools). Install `platforms;android-36`, `build-tools;35.0.0`, and `platform-tools` with `sdkmanager`. Set `ANDROID_HOME` to that SDK path.

## Trying SSH

1. On the phone, connect Tailscale and open **tmux Remote**. Copy its public key and add it to `~/.ssh/authorized_keys` for the host user who owns the tmux sessions.
2. On the host, run `ssh-keygen -lf /etc/ssh/ssh_host_ecdsa_key.pub -E sha256` via a trusted connection. Paste just the `SHA256:…` fingerprint into the app along with the host name, SSH user, and port. The prototype expects an ECDSA host key.
3. Open a pane. Switch between Wi-Fi and cellular, then check that the same pane comes back without resending input.

This first version saves one host. It polls plain-text pane snapshots over SSH rather than emulating a terminal. Tap a tmux window to see its splits, then tap a pane for the full-width view. It supports one-line replies (sent with Enter) and the two split directions. It uses the selected user's default tmux socket and ordinary public-key SSH over Tailscale, not the separate Tailscale SSH feature. No host companion service is needed.

For the optional JVM integration test, run `scripts/test-ssh.sh` in a disposable Linux container with OpenSSH server, tmux, Python 3, PAM support, and permissions to run `sshd`. The fixture listens on loopback only and uses disposable keys and a separate tmux socket.

## Runtime testing

This container has no `/dev/kvm`. The software emulator did not finish booting within six minutes and was removed along with its system image. Use a physical phone or create an AVD with Android Studio's Device Manager on a KVM-capable host. Use the phone for a real Wi-Fi-to-cellular handoff test.

## Handoff notes

- **Verified:** The user booted an emulator outside the container and manually confirmed SSH login, session discovery, a reply, and a split on their remote host. The later pane-map build passed the build and local OpenSSH/tmux tests, including nested split geometry and transport reconnect. The new map hasn't had a recorded emulator checklist run, and Android network reconnect and a real phone handoff remain unverified. Start with [EMULATOR-QA.md](EMULATOR-QA.md).
- **Reconnect contract:** Reopen SSH and refresh the same pane, keyed by the tmux server instance and session/window/pane IDs. If the pane is gone, don't redirect input to a different one. Never automatically retry a reply or split whose outcome is unclear. The foreground UI polls snapshots; there is no background monitoring or persistent terminal stream in this version.
- **Next improvements, not commitments:** Check readability in the focused view for real agent output and make `Reconnecting…` more diagnostic (e.g. refused connection versus timeout). Multiple saved hosts are still part of the spec. Don't change transports just to improve reconnect; verify the existing SSH approach first.
- **Lost phone:** If hosts are reachable only over the tailnet, remove the phone from Tailscale to cut off that route. Remove its public key from each host's `authorized_keys` to block new SSH logins independently of Tailscale; removing the key alone doesn't end established SSH sessions.
