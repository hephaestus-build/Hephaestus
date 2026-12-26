---
"hephaestus": patch
---

If GitLab or Outline refuses or does not answer when Hephaestus registers its webhook, the page of the integration now says so until the webhook works. Workspace admins get an email if GitLab or Outline refuses, or if it does not answer for an hour. Hephaestus tries again after 5 minutes, and then at least once an hour. If you enter a new token or API key, it tries at once. Before, it could wait up to 6 hours, and the page showed no problem in that time. When the webhook works again, Hephaestus starts a sync by itself to read what it missed.
