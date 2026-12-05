---
"hephaestus": patch
---

SARIF export of a scan now covers only repositories that are public on GitHub or GitLab, as the privacy decision for exports says. For a repository that Hephaestus last recorded as not public, **Export SARIF** is unavailable and says why. The check runs at export time, against what Hephaestus last recorded, as public activity pages do. A sync must have confirmed the repository public within `hephaestus.public-activity.repository-visibility-max-age`, 48 hours by default. GitHub's webhook, and on GitLab a system hook, usually record a repository made private at once. Otherwise the next sync records it, or the confirmation ages out. If no sync or event confirms a public repository within the maximum age, export stays unavailable until one does.
