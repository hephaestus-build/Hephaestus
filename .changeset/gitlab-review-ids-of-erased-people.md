---
"hephaestus": patch
---

Erasing a person's data now replaces the IDs of their GitLab approvals and reviews. These IDs could still identify who reviewed a merge request after erasure. The upgrade also replaces old IDs and removes retained evidence files that contain them. A later sync leaves reviews from erased contributors alone.

Stop the server and review runtimes before this upgrade. Use a verified backup and the privacy recovery procedure if you need to restore the database. The migration cannot restore erased IDs or files.
