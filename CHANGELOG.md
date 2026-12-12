# Changelog

## Unreleased

## 0.2.1

- Tap the composer’s mode button to switch directly between Draft and Direct.
- Pane output defaults to no wrapping; saved preferences still apply.
- Set or change the remote Undo shortcut from the withdrawal dialog.

## 0.2.0

- Renamed the app to TmuxPeeker. Existing installs keep their saved hosts and SSH key.
- Long pane titles stay still and can be dragged horizontally to read the rest.
- Opt in to live pane refresh per host. On tmux 3.8, output events trigger snapshots without attaching a client. Older hosts poll unless control-mode attachment is separately enabled.
- Two-finger scrolling inside mouse-enabled panes sends wheel events during the swipe instead of waiting for release.
- Withdraw the last Send with a configurable editor Undo key and restore the text to the local draft.
- Clear or restore an unsent draft without sending any keys to the pane.
- Open the keyboard when entering Draft or Direct, and group draft sends as one paste by default in recognized shells.
