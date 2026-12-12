# Changelog

## Unreleased

- Opt in to live pane refresh per host. tmux output events trigger snapshots so host-side scrolling and edits show up sooner, with ordinary polling if events are unavailable.
- Two-finger scrolling inside mouse-enabled panes sends wheel events during the swipe instead of waiting for release.
