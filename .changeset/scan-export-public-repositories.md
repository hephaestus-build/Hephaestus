---
"hephaestus": patch
---

SARIF export of a scan now covers only repositories that are public on GitHub or GitLab, as the privacy decision for exports says. For a repository that Hephaestus recorded as private or internal, **Export SARIF** is unavailable and says why. The check runs at export time, against what Hephaestus last recorded, as public activity pages do. A sync must have confirmed the repository public within `hephaestus.public-activity.repository-visibility-max-age`, 48 hours by default. GitHub's webhook usually records a repository made private at once. Otherwise, a repository made private still exports until the next sync records the change or the confirmation ages out. If the scheduled sync of a public repository fails for longer than the maximum age, export stays unavailable until a sync confirms it.
