---
"hephaestus": patch
---

SARIF export of a scan now covers only repositories that are public on GitHub or GitLab, as the privacy decision for exports says. For a private or internal repository, **Export SARIF** is unavailable and says why. The check runs at export time, as public activity pages run theirs: a sync must have confirmed the repository public within `hephaestus.public-activity.repository-visibility-max-age` (48 hours by default). If the scheduled sync of a public repository stops or fails for longer than that, an admin's export refuses it until a sync confirms it again.
