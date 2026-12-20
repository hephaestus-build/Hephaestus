---
"hephaestus": patch
---

The server now refuses to start when the URL of the GitLab instance has a path, such as `https://example.com/gitlab`, and names the setting. Before, it started and every request to GitLab failed. Set `config.gitlab.oauthBaseUrl` to the origin of the instance.
