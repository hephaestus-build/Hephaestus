---
"hephaestus": patch
---

Erasing a person's data now also replaces the ID of each of their GitLab approvals and reviews. GitLab sync derived that ID from the person's GitLab user ID, so it still showed who had reviewed which merge request after the erasure. Hephaestus also no longer counts a GitLab review of an erased person as anyone's review in practice checks or item listings. A later sync writes no new review for them. GitLab reviews erased before this release keep their old ID for now.
