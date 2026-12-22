---
"hephaestus": patch
---

Hephaestus now leaves a stored GitLab webhook or Outline subscription alone if it posts to another public address. Before, a restored copy of the database at its own address could replace and remove the webhooks of the live installation. The GitLab page of a workspace says when a webhook sends its events to another address. If you move Hephaestus to a new address, delete the old webhooks in GitLab and the old subscriptions in Outline. The next check then registers new ones. Until then, new work shows only after a sync.
