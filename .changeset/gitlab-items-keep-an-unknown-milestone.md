---
"hephaestus": patch
---

A GitLab synchronization now stores the milestone of an issue or merge request also when no list of milestones gave it before.
Before, the issue or merge request stayed without its milestone until it changed in GitLab.
An item that an earlier version stored without its milestone gets it when the item changes in GitLab.
