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

Use **Hosts → Add host** to save another SSH connection. Each profile saves its own host fingerprint and last focused pane, and only the active profile connects. The existing single-host settings migrate automatically; all profiles use the same phone key, which must be authorized on each host. Removing a profile does not revoke that key on the host.

**Sessions** and **Windows** are two tabs under the active host's name. The browser only shows connection status when it is not connected. If no window has been selected, **Windows** opens window 0 (or the lowest existing index) of the most recently accessed session. If none have been accessed, it uses the newest session. Switching back to **Sessions** (or using Android Back from **Windows**) keeps the current window available and preserves the list's scroll position. Use **New session** on **Sessions** to create a detached session on the connected host, even if none exist yet. The list sorts by name, last access, or creation date. Last access is the newer of opening the session in this app or attaching to it in tmux. Background refreshes do not count as access. Both date orders put the newest sessions first.

The app polls pane snapshots over SSH rather than emulating a terminal. Tap a tmux window to see its splits. The scrollable tab strip in the layout lets you browse windows in the same session. Tap **+** beside the strip to add a window without changing the active window on any attached tmux client. Drag a tab’s dotted grip to reorder it in tmux, or drag a pane’s grip onto another pane to swap their positions. Mouse users can also click and drag the tab or tile itself; on touch, holding the tab or tile before dragging still works. A translucent copy of the pane or tab follows the pointer while dragging. Panes and tabs slide into their new positions when the updated layout arrives from tmux. The pane number labels the slot; the `ID:` label stays with the running program. **View window** shows the live contents of all its panes in their tmux positions; drag to pan on either axis or use the text-size controls to see more at once. The window view is read-only and shows the visible grid, not scrollback. Tap a pane in either view to read and interact with it in a full-height view. The slim green toolbar scrolls the pane title if it does not fit. Android Back returns to the view you came from, preserving your pan position in the live window. Swipe up from the bottom grip to open the composer without summoning the keyboard. Tap the reply field to bring the keyboard up in the space below the reply controls; the toolbar stays fixed. Swipe down from the composer grip or use Android Back to hide it without clearing the draft. The grips also work with taps, and **Pane options → Reply** opens the composer. **Pane options** contains the active host and connection status, host switching, wrapping, text size, terminal colors, and both split directions. Turning wrapping off lets you pan horizontally without resizing the remote window. The focused view renders foreground and background colors plus common emphasis from tmux’s styled capture, not full terminal escape handling. Turn colors off for plain text. Scrolling into history holds the visible snapshot while polling continues; **Jump to latest** resumes live output.

The composer key strip has **Macros**, **Mod**, **Enter**, **Send**, and **Esc**. **Send** types the draft literally without a trailing key. **Mod** arms Ctrl, Alt, or Shift for the next **Enter** or **Esc** only; editing or sending the local draft does not consume it. For Pi setups that distinguish Ctrl+Enter, choose **Mod → Ctrl → Enter** after typing. The standalone **Keys** menu remains available in Pane options with the composer closed. The app does not change tmux settings or depend on a desktop terminal. It uses the selected user's default tmux socket and ordinary public-key SSH over Tailscale, not the separate Tailscale SSH feature. No host companion service is needed.

In the layout map, swipe right to open the **Commands** drawer or tap its button. Shortcuts are grouped under **Pane** (split beside or below, move to a new or existing window, close), **Window** (rename, choose a named layout, move to another session, close), and **Session** (rename, close). Moving a pane into an existing window or moving a window to a different session opens the destination in the app. Close shortcuts ask for confirmation with the exact target. The raw tmux `:` prompt sits below the shortcuts. The selected pane is the default target for commands that accept a target. Raw commands can explicitly target other panes or change server-wide state. They run through `source-file -t … -` on the remote tmux server, without an attached terminal. Command drafts and results stay in memory.

For the optional JVM integration test, run `scripts/test-ssh.sh` in a disposable Linux container with OpenSSH server, tmux, Python 3, PAM support, and permissions to run `sshd`. The fixture listens on loopback only and uses disposable keys and a separate tmux socket.

## Runtime testing

This container has no `/dev/kvm`. The software emulator did not finish booting within six minutes and was removed along with its system image. Use a physical phone or create an AVD with Android Studio's Device Manager on a KVM-capable host. Use the phone for a real Wi-Fi-to-cellular handoff test.

## Pi workflow prototype

Build and test this flow in the focused pane before extracting the reusable parts into the workflow framework. Keep Pi-specific bindings and shortcuts out of the general-purpose defaults. Build it in steps:

- **Directory navigation:** Swipe up in a focused pane, then tap **Files**. The file browser takes the place of the output above the composer. It starts at tmux's `pane_current_path` and lists entries over SFTP on the existing SSH connection, without typing into the pane. **Up**, **Pane dir**, and **Home** navigate; **Copy path** copies the displayed directory to Android's clipboard. Dotfiles and dot-folders are hidden by default; the **Hidden** toggle remembers your choice. If tmux can't report the path, or SFTP can't see it (e.g. a different filesystem namespace), try **Home**. Use **Pane** or Android Back to return to the output, preserving both the reply draft and the terminal's scroll position. Send and remote keys are disabled while browsing. SFTP must be enabled on the SSH host for Files, but not for tmux itself.
- **Other side tasks:** Reuse that temporary area above the composer for things like file previews (`cat`), opening files in a separate editor pane (`vim`), or explicit copy/move/delete (`cp`, `mv`, `rm`) actions. Confirm destructive actions against the exact remote path. Keep browsing separate from **Open shell here**, changing an existing shell's directory, or starting a different Pi project. Never send shell commands blindly to a pane that might be running Pi.
- **Pi input:** Make Vim-style editing and submission easy without typing control keys into the draft. Keep typing, Esc, and submission distinct; offer a configurable submit key for setups that support Ctrl+Enter. Explore multiline drafts and dictation into the local draft, with explicit send.
- **Command keyboard:** Add an explicit keyboard show/hide control that leaves the composer and draft in place. Start with the Android keyboard plus a Termux-style row for keys like Esc, Ctrl, Tab, arrows, and common shell/coding punctuation instead of building a separate Android keyboard first.
- **Local clipboard:** Make copying selected pane output and pasting from Android's clipboard easy. Paste into the editable draft by default without sending or pressing Enter.
- **Pi slash commands:** Use **Macros → Edit macros** to save drafts such as `/model`, one per line. Picking a macro only fills the draft; it asks first if it would replace unsent text. **Send** transfers that text without pressing a key.

Ideas to try once the basics work: pinned/recent project directories per host, **Open Pi here** in a new pane without disturbing the current agent, and a quick way to copy the current path.

## Later idea: installable workflows

Keep the base app and its workflow framework open source. A future app-store build could let users import a workflow plugin from their own repository without editing, forking, or rebuilding the app. Forking and compiling against the same framework should remain an option for deeper customization. The Pi workflow can be the first example of how both paths fit together.

A starting point to explore is a versioned, declarative workflow package for views, key bindings, and app-supported actions. Before accepting remote packages, decide how users approve their actions and updates, and check store requirements before considering any dynamically loaded code. This is a design idea, not a prerequisite for the initial public source repository.

## Handoff notes

- **Verified:** The pane-map build passed the build and local OpenSSH/tmux tests. With a disposable tmux session on the saved host, emulator QA passed SSH login, pane browsing, a reply, both split directions, and restoring the same pane after an app restart. Disabling Wi-Fi and mobile data on the emulator removed its default network; the app showed `Reconnecting…` and then returned to `Connected` in the same pane with exactly one copy of the reply. The multi-host build migrated the original profile in place, connected to two SSH hosts, and restored each host’s own pane and distinct reply when switching. Force-stopping and relaunching preserved both profiles and their selections. A real phone handoff is still untested. See [EMULATOR-QA.md](EMULATOR-QA.md).
- **Reconnect contract:** Reopen SSH and refresh the same pane, keyed by the tmux server instance and session/window/pane IDs. If the pane is gone, don't redirect input to a different one. Never automatically retry a reply or split whose outcome is unclear. The foreground UI polls snapshots; there is no background monitoring or persistent terminal stream in this version.
- **Next improvements, not commitments:** Check readability in the focused view for real agent output and make `Reconnecting…` more diagnostic (e.g. refused connection versus timeout). Don't change transports just to improve reconnect; verify the existing SSH approach first.
- **Lost phone:** If hosts are reachable only over the tailnet, remove the phone from Tailscale to cut off that route. Remove its public key from each host's `authorized_keys` to block new SSH logins independently of Tailscale; removing the key alone doesn't end established SSH sessions.
