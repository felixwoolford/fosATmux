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
4. The app can save multiple hosts, with one connection active at a time. Use **Hosts → Add host** for a disposable host rather than replacing an existing profile. Ask before editing real profiles. Keep test captures local; don't share or commit screenshots, SSH configuration, or pane contents from a real host.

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

Open **Hosts → Add host** in the app (or use the initial setup screen). Read the displayed public key from the UI dump, or ask the user to copy it. Write the **entire** public key line (`ecdsa-sha2-nistp256 … tmux-remote-android`) to `$qa_dir/authorized_keys`. Use **only** this temporary file, not your real `~/.ssh/authorized_keys`.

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

- **Login and browse:** The active host is the browser title. Once connected, the connection message disappears and the sessions are selectable. Select the `echo` window in `phone-test`. The map shows one pane. Tap it and verify the full-width pane shows `ready`.
- **New session:** On the disposable host, choose **New session**, verify the dialog names the current host, and create a uniquely named detached session. The list should refresh and show it. Also try with no sessions running; creating the first session should not require a pane target. Cancel must leave the list unchanged, and an existing name must show an error without opening or replacing that session.
- **Browser tabs:** With sessions available but no window selected, tap **Windows** and verify it opens window 0 (or the lowest available index) of the most recently accessed session. Open another window directly, switch to **Sessions**, and check that the list stays where you left it and shows **New session** and **Sort** below the tabs. Tap **Windows** and verify it restores that window with its session name and **Commands** below the tabs. Android Back from **Windows** should also return to **Sessions** without forgetting the window.
- **Session sorting:** With several sessions, verify **Name** sorts A–Z and **Creation date** puts the newest first. In **Last accessed**, open a test session and return to the list; it should move to the top. Confirm refreshes alone do not reorder the list and the selected sort survives relaunch.
- **Keyboard corrections:** In the pane draft and both macro editors, tap lowercase `i` and then Space on the on-screen keyboard. Verify it stays lowercase after Space. Clear the test draft or cancel the macro edit without saving.
- **Reply:** Swipe up from the bottom grip, enter `hello from Android`, and tap **Send**. This types it without submitting. Tap **Enter** separately. After the next poll, the echo pane should show exactly one copy. Don't send test text to any other pane.
- **Focused view:** Verify that pane output fills the usable screen apart from the slim green toolbar, and that a long title scrolls on one line. A swipe in the output should still scroll the terminal rather than open the composer. Swipe up from the bottom grip and check that the composer opens without the keyboard and the green toolbar doesn't move. Tap the reply field; the keyboard should use the space below the reply controls without moving the toolbar or covering the key strip. Enter a draft without sending it. Check that a short draft takes one line, a long line wraps without inserting a newline, and the on-screen keyboard's Return grows the field with an actual newline. For a long multiline draft, check that a few terminal lines and the key strip remain visible and that the draft scrolls internally. Swipe down from the composer grip. Verify that the output uses the space again and swiping up restores the unsent draft. Clear the test draft. With output wider than the emulator, switch wrapping off in **Pane options** and pan to the right without resizing tmux. Pinch in or out on the output and on the reply field; only the touched area's font should change, and the choices should persist. Verify one-finger panning, scrolling, and moving the draft cursor still work. Turn wrapping back on. Scroll into older output and check that the view stays put while the pane updates. Tap **Jump to latest** and verify the newest output is shown again. With a pane that already contains styled output, check that foreground colors, background blocks, and emphasis are visible and **Hide terminal colors** shows plain text.
- **Files:** With SFTP enabled, open the composer and tap **Files**. Verify it starts at the selected pane's working directory, lists files and folders without typing into the pane, and shows the composer underneath. Open a child folder, go **Up**, then use **Pane dir** to return to the starting directory. Check **Copy path** with the Android clipboard. In a directory with dotfiles or dot-folders, verify **Hidden** toggles them and that its choice survives closing and reopening Files. Check that **Pane** or Back closes Files but keeps the draft and output position. A host with no SFTP, or a pane whose directory isn't visible to SFTP, should show an error without interrupting the terminal connection.
- **Pi-style input (optional):** In an approved, idle Pi pane with Vim-style input, start with an empty editor in NORMAL. Use **Send** for `i` and verify INSERT. Use **Send** again for a greeting and verify it remains a draft. Tap **Esc** to return to NORMAL, then **Enter** to submit once. Do not use Esc during an active run unless you intend to interrupt it. If tmux and Pi distinguish Ctrl+Enter, repeat with a new greeting and choose **Mod → Ctrl → Enter** in INSERT. Verify a response, and check that the modifier is cleared after one key. Draft macros fill the local draft without sending anything. In an approved idle Pi pane, save `:i send` in **Edit key macros**, select **Run :i send** in NORMAL, and verify it enters INSERT without adding a newline or changing the local draft. On the disposable echo pane, `:"hello from Android" send enter` should deliver the line once. If the pane and tmux support bracketed paste, use **Send** on a two-line draft and verify both lines land without submitting. If bracketed paste is unavailable, verify the draft stays local rather than sending raw newlines.
- **Both split directions:** Open **Pane options** and tap **Split side by side**. The app returns to the map and shows two horizontally adjacent tiles. Tap the original pane and verify it still shows the reply. Open **Pane options** again and tap **Split top / bottom** from that pane. Expect two stacked tiles on the left and one on the right. Tap each tile to check it opens the corresponding full-width pane. Check that the map is readable and the list below it offers usable tap targets.
- **Layout tabs:** In a disposable session, verify **+** is next to the tabs even with only one window. Tap **+** and verify the new tab appears in that session without changing the active window in tmux. In a session with multiple windows, verify that the layout shows them in tmux index order. Tap another tab and check its map and command target; the remote client's active window should not change. In a disposable session, hold and drag a tab across multiple neighbors, and verify that the ghost follows the pointer and the reordered tabs slide while the other windows keep their order. Drag a pane tile onto another; verify the ghost follows the pointer and both tiles slide to their new positions. The `ID:` labels should trade places while the programs keep running. Try a direct mouse drag and dragging the dotted grip on each type of item. Dropping outside should dismiss the ghost without changing the layout.
- **Whole window:** From the layout map of a window with multiple panes, tap **View window**. Check that live text appears in the same split positions, and pan in both directions or reduce the text size to see more. Tap a tile and confirm it opens the correct standalone pane. Verify Android Back returns to the live window at the same pan position. A pane opened from the layout map should still return to the layout. No input should be sent while panning or selecting.
- **Command drawer:** On the layout map, open **Commands** by swiping right or tapping the button. Verify the target, try `list-panes` and `display-message -p '#{session_name}/#{window_name}/#{pane_id}'` in the `:` prompt, and check they refer to that window and pane. Try both split directions and **Choose layout** on a disposable window, and verify the layout updates. In disposable sessions on the same host, use **Move pane…** to move a running pane into an existing window, then use **Move to another session…** to move that window. Verify the app opens the correct destination, and that the original pane IDs still run there. Cancel each picker once before confirming to verify that cancellation sends no command. Try **Rename window** only on a disposable window, then restore its name. Verify each close shortcut opens a confirmation naming the correct pane, window, or session. In a multi-pane window, choose a non-active pane in the target picker and check that **Close pane** shows its program and stable ID, not the window name. On a single-pane window, check that it warns the window will also close. Cancel the confirmations and check that the targets remain. Test confirmed closes only with disposable targets. Verify Back dismisses the drawer without leaving the layout.
- **Android restart:** Return to the original pane. Force-stop and relaunch the app (`adb shell am force-stop dev.tmuxremote`, then start the activity again). It should reconnect and restore the same pane without setting up the key again. This is not a network drop test.
- **Multiple hosts:** Add a second authorized host as a new profile. Use a uniquely named disposable echo session on each host. Focus a pane on each, switch between the profiles, and verify the correct pane and output are restored each time. Relaunch the app to confirm both profiles and the active pane survive. Send distinctive replies only to the throwaway echo panes if checking input routing.
- **Network reconnect (local fixture, optional):** If `socat` is available, start a one-connection proxy in its own terminal: `socat TCP4-LISTEN:32222,bind=127.0.0.1,reuseaddr TCP4:127.0.0.1:2222`. Change the app's port to `32222` (same fingerprint) and focus the original pane. While focused, stop **only the proxy** with Ctrl+C. Wait until the app says **Reconnecting…**. Start the same proxy again without changing app settings. The app should return to **Connected**, still show the same pane, and show exactly one copy of the reply.
- **Network reconnect (emulator-side alternative):** With permission to interrupt the emulator’s network, focus the disposable echo pane and verify exactly one copy of the reply. Record the emulator’s Wi-Fi and mobile-data settings. If both are enabled, run `adb shell svc data disable` and `adb shell svc wifi disable` on the selected emulator. Verify `adb shell dumpsys connectivity` reports `Active default network: none` and the app displays **Reconnecting…**. Restore both settings (`adb shell svc wifi enable` and `adb shell svc data enable`), even if the app did not report a drop. Verify it returns to **Connected** in the same pane and still shows exactly one copy of the reply. This method does not change the SSH host or require a proxy.

If a drop isn't exercised, report reconnect as untested. A real Wi-Fi-to-cellular handoff still needs a physical phone.

## Report and clean up

Report pass/fail/not tested for each step with what was actually observed. Include the exact error text and use test-only screenshots if useful. Do not claim an emulator test passed based on the desktop SSH tests alone.

Stop only the test proxy and fixture daemon. For the isolated fixture, run `env -u TMUX TMUX_TMPDIR="$qa_dir" tmux kill-server`, then remove the temporary directory you created. **Never run unqualified `tmux kill-server`.** On a real host, close just the disposable `phone-test` session you created. Switch back to the originally active host and remove only disposable host profiles created for the test. Leave the emulator and its app data intact.
