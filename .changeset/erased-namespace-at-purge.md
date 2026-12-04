---
"hephaestus": patch
---

Person erasure now removes the person's login from a personal workspace that is purged after the erasure ran, also after the erasure is complete. Before, only a workspace that was already purged lost the login, and a workspace purged later kept it. Erased connections are now named `Erased connection`.

Erasures that were unfinished at the upgrade run their installation step once more. A workspace that such an erasure already renamed can get a new `erased-<id>` name once. An erasure that completed before this release does not remove the login of a workspace purged later.

**Operators:** stop every role for this upgrade. See the migration guide.
