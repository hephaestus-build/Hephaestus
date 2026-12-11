---
"hephaestus": patch
---

The server now refuses unscoped queries even if an old configuration sets `HEPHAESTUS_TENANCY_ENFORCEMENT` to `log` or `off`. It also checks which keys can select or change shared GitHub and GitLab data.
