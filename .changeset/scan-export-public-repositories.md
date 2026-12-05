---
"hephaestus": patch
---

SARIF export of a scan now covers only repositories that are public on GitHub or GitLab, as the privacy decision for exports says. For a private or internal repository, **Export SARIF** is unavailable and says why. The check runs when you export and needs a recent sync to have confirmed the repository public, as public activity pages do, so a repository that became private after its scan does not export either.
