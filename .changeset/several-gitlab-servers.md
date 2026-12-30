---
"hephaestus": minor
---

One instance can now use several GitLab servers, for example gitlab.com and a self-managed one. People sign in at each server, and a workspace can connect groups from each. The new optional chart value `config.gitlab.servers` declares each further server. [Connect GitLab](https://docs.hephaestus.build/admin/connect-gitlab#gitlab-instances-and-workspaces) has the steps. An instance with one GitLab server needs no change.
