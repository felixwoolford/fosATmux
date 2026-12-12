# Changelog

## Unreleased

- Opt in to live pane refresh per host. On tmux 3.8, output events trigger snapshots without attaching a client. Older hosts poll unless control-mode attachment is separately enabled.
- Two-finger scrolling inside mouse-enabled panes sends wheel events during the swipe instead of waiting for release.
- Withdraw the last Send with a configurable editor Undo key and restore the text to the local draft.
- Clear or restore an unsent draft without sending any keys to the pane.
- Open the keyboard when entering Draft or Direct, and group draft sends as one paste by default in recognized shells.
