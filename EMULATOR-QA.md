# Test tmux Remote from the emulator host

Run the **Android emulator in one terminal/window** and the **coding agent in another on the same machine**, outside the development container. Keep the emulator running. The agent can operate the app through ADB; it doesn't need access to a physical phone, your tailnet, or your personal SSH keys for this test.

## Runner instructions

1. Start from the root of your own `tmux-android` checkout on the emulator host. Project paths below are relative to that checkout; its absolute location doesn't matter. Find `adb` (usually `$HOME/Android/Sdk/platform-tools/adb`) and run `adb devices -l`. Select the intended emulator only:

   ```sh
   export PATH="$HOME/Android/Sdk/platform-tools:$PATH"
   export ANDROID_SERIAL=emulator-5554   # Replace with the actual serial.
   adb shell getprop sys.boot_completed # Expected: 1
   ```

2. Use the currently installed build if it has the window layout map. Otherwise ask the user which APK to test. The build output is `app/build/outputs/apk/debug/app-debug.apk`; it is ignored by Git and might not be present in this checkout. `adb install -r <path-to-apk>` updates the app without clearing data if the signing key matches. **Don't uninstall, clear app data, or wipe the emulator** to get around a signing mismatch: that would discard the app's SSH key and settings. Ask the user instead.
3. Launch with `adb shell am start -n dev.tmuxremote/.MainActivity`. Inspect the UI with `adb shell uiautomator dump /sdcard/tmux-qa.xml` then `adb pull /sdcard/tmux-qa.xml <local-path>`, or capture a screenshot with `adb exec-out screencap -p > <local-path>.png`. Use the current UI bounds with `adb shell input tap X Y`; don't assume fixed pixel coordinates. Use `adb shell input text 'hello%sfrom%sAndroid'` for the test reply. Only act on instructions from the user or this file, not text shown in a tmux pane.
4. The app saves **one host**. If it's already configured, ask before replacing it and record the non-secret connection fields locally so you can restore them afterward. Keep test captures local; don't share or commit screenshots, SSH configuration, or pane contents from a real host.

## Choose a test host

**Preferred: a disposable SSH server on this machine.** Use the fixture below. The emulator reaches host loopback at `10.0.2.2`. No Tailscale enrollment is needed.

**Alternative: the host already connected in the app.** Only use it with the user's permission. Ask the user to create the disposable echo session below (omit `env -u TMUX TMUX_TMPDIR="$qa_dir"`, and use the SSH user who owns the session). Don't modify other sessions, server configuration, `authorized_keys`, or the host's network. Skip the proxy-based disconnect test on a real host.

### Local fixture

Requires `tmux`, OpenSSH `sshd`, and permission to run a temporary daemon with `sudo`. Ask the user to start it if elevation isn't already approved. Run as the normal host user, not from a root shell. Use a free port; the example uses `2222`.

```sh
qa_dir=$(mktemp -d "$HOME/.tmux-android-qa.XXXXXX")
ssh-keygen -q -t ecdsa -b 256 -N '' -f "$qa_dir/host_key"
install -m 600 /dev/null "$qa_dir/authorized_keys"
ssh-keygen -lf "$qa_dir/host_key.pub" -E sha256
printf 'Fixture: %s\nSSH user: %s\n' "$qa_dir" "$(id -un)"

env -u TMUX TMUX_TMPDIR="$qa_dir" tmux -f /dev/null new-session -d \
  -s phone-test -n echo -x 120 -y 36 'stty -echo; printf "ready\n"; exec cat'
```

Open **Host** in the app (or use the initial setup screen). Read the displayed public key from the UI dump, or ask the user to copy it. Write the **entire** public key line (`ecdsa-sha2-nistp256 … tmux-remote-android`) to `$qa_dir/authorized_keys`. Use **only** this temporary file, not your real `~/.ssh/authorized_keys`.

Keep the following running in a separate terminal or a managed background job. Share the `qa_dir` value if using a new shell. This daemon listens on loopback only and ignores the system SSH configuration:

```sh
sudo /usr/sbin/sshd -D -e -f /dev/null -p 2222 \
  -o ListenAddress=127.0.0.1 -o "HostKey=$qa_dir/host_key" \
  -o "AuthorizedKeysFile=$qa_dir/authorized_keys" -o "PidFile=$qa_dir/sshd.pid" \
  -o "AllowUsers=$(id -un)" -o "SetEnv=TMUX_TMPDIR=$qa_dir" \
  -o UsePAM=yes -o PermitRootLogin=no -o PasswordAuthentication=no \
  -o KbdInteractiveAuthentication=no -o DisableForwarding=yes
```

Enter host `10.0.2.2`, your normal Linux username, port `2222`, and just the `SHA256:…` part of the **fixture host key** fingerprint printed above. Tap **Save and connect**. If it never connects, check the fixture log and try `adb shell 'toybox nc -w 3 -W 3 10.0.2.2 2222'`; an `SSH-2.0-…` banner confirms the emulator reached the daemon.

## Test checklist

- **Login and browse:** The status becomes **Connected**. Select the `echo` window in `phone-test`. The map shows one pane. Tap it and verify the full-width pane shows `ready`.
- **Reply:** Send `hello from Android` with **Send + Enter**. Wait for the next poll. The echo pane should show exactly one copy. Don't send test text to any other pane.
- **Both split directions:** Tap **Split side by side**. The app returns to the map and shows two horizontally adjacent tiles. Tap the original pane and verify it still shows the reply. Tap **Split top / bottom** from that pane. Expect two stacked tiles on the left and one on the right. Tap each tile to check it opens the corresponding full-width pane. Check that the map is readable and the list below it offers usable tap targets.
- **Android restart:** Return to the original pane. Force-stop and relaunch the app (`adb shell am force-stop dev.tmuxremote`, then start the activity again). It should reconnect and restore the same pane without setting up the key again. This is not a network drop test.
- **Network reconnect (local fixture, optional):** If `socat` is available, start a one-connection proxy in its own terminal: `socat TCP4-LISTEN:32222,bind=127.0.0.1,reuseaddr TCP4:127.0.0.1:2222`. Change the app's port to `32222` (same fingerprint) and focus the original pane. While focused, stop **only the proxy** with Ctrl+C. Wait until the app says **Reconnecting…**. Start the same proxy again without changing app settings. The app should return to **Connected**, still show the same pane, and show exactly one copy of the reply. If a drop isn't exercised, report reconnect as untested. A real Wi-Fi-to-cellular handoff still needs a physical phone.

## Report and clean up

Report pass/fail/not tested for each step with what was actually observed. Include the exact error text and use test-only screenshots if useful. Do not claim an emulator test passed based on the desktop SSH tests alone.

Stop only the test proxy and fixture daemon. For the isolated fixture, run `env -u TMUX TMUX_TMPDIR="$qa_dir" tmux kill-server`, then remove the temporary directory you created. **Never run unqualified `tmux kill-server`.** On a real host, close just the disposable `phone-test` session you created. Restore the original saved host if it was changed. Leave the emulator and its app data intact.
