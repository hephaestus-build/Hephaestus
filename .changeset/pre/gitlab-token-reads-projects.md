---
"hephaestus": patch
---

**Replace token** for GitLab now also checks the projects. If your workspace monitors projects, access to the group is no longer enough. The new token must read at least one private project that the workspace monitors, or all of them if none is private. If it cannot, the page says so and the stored token stays.
