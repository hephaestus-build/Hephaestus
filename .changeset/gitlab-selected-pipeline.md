---
"hephaestus": patch
---

A GitLab pipeline for a branch or another merge request could change the check status of a merge request with the same commit. Hephaestus now verifies which pipeline GitLab selected for that merge request.

If a GitLab project reuses an issue number, a merge request no longer links to the replacement issue on the strength of the number alone. An incomplete list from GitLab no longer clears the stored links.
