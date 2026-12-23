---
"hephaestus": patch
---

Hephaestus now leaves a stored GitLab webhook or Outline subscription alone if it posts to another public address and no instance admin confirmed a move. The GitLab page of a workspace says when a webhook sends its events to another address. If you move Hephaestus to a new address, confirm the move on **Instance settings** first. The next check then replaces the webhooks and the subscriptions. Without a move, delete a webhook that no other installation uses, and the next check registers a new one. Until then, new work shows only after a sync.
