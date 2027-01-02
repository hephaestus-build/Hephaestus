---
"hephaestus": patch
---

GitLab webhooks and Outline change notifications stay in place until their replacement is registered. Before, a failed replacement could remove the old one, and new activity did not reach Hephaestus until a later check. If GitLab refuses the new webhook of a project that already has one, that project keeps its old webhook. If a group webhook must change to project webhooks, it stays until GitLab accepts a webhook on every monitored project.
