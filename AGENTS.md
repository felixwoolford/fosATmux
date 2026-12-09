# Project direction

Build an Android app that makes remote tmux sessions easy to navigate over Tailscale using standard SSH. The audience is power users who already know tmux and have their own workflows. Streamline what they already do rather than imposing a workflow.

## Build the app and framework before publishing

UI and UX are the immediate focus. Make it easy to switch hosts, browse sessions and windows, see the pane layout, and focus a pane to read or interact with it. Keep the base useful for ordinary tmux workflows, not tied to Pi or to the maintainer’s setup.

Build a customization framework alongside the app and the maintainer’s Pi-focused version, before publication. Use the real workflow of monitoring and interacting with Pi coding agents to test and refine how forks customize the app without rewriting shared tmux, SSH, and navigation code. Let that use case validate the framework, not dictate the base app’s defaults. Aim for straightforward customization in source; a runtime plugin system is not a requirement.

## Polish and publish the source

Once the base app, framework, and example workflow are working, polish and document them. Publish the general-purpose app and framework in a public source repository, with the maintainer’s Pi workflow included as a working example. The goal is for power users to fork and rework the code to taste. A Play Store release is not the plan.

## Development

Use the Android emulator for runtime QA. It can run on the host while the agent connects through ADB from its sandbox; see `EMULATOR-QA.md`. Keep credentials, private keys, and private host details out of source and commits. Use Git to checkpoint tested changes.
