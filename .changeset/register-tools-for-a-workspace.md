---
"hephaestus": minor
---

Admins can register Slack, Outline and Figma apps for a workspace, an organization or the instance.
They can see when each secret was set and which connections a change affects.
Instance admins see a count across organizations.
Disabling an app stops new connections through it.

Each Slack app has its own signing secret and webhook addresses.
Follow [Connect Slack](https://docs.hephaestus.build/admin/connect-slack) to register the app and set the addresses in Slack. Deleting a workspace also deletes the apps that were registered only for it, with their secrets.
