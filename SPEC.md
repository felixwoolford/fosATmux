# tmux Android — initial spec

- Add hosts manually. Automatically list their tmux sessions and browse sessions, windows, and panes from Android.
- Read live pane output and reply to coding agents. After a connection drop, reconnect and return to the same pane if it still exists.
- Make tmux management, especially splitting panes, easy without typing commands. Show the window's split layout and let the user tap a pane to focus it at full width. General shell command entry is secondary.
- Use standard SSH over Tailscale with an app-generated key unique to the phone. Keep the private key in Android Keystore and credentials and private device details out of the repository. No companion host service.
