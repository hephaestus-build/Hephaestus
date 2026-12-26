---
"hephaestus": patch
---

Hephaestus now confirms a person who reads a private GitLab project only through an invited group. At each sync, it asks GitLab who can read each private project, also through invited groups. These projects can then show in Activity, and the mentor can use other people's work from them in its answers.

For a private repository, GitHub and GitLab both use the workspace's own list of readers. Internal repositories still use the list of collaborators. On GitHub, a listing that stops now hides a private repository at once, until the next complete list.

After the upgrade, the mentor does not name other people's work of a private GitLab project until the first sync has listed its readers. With the default schedule, this takes about one hour. Activity hides these projects for the same time. No action is necessary.
