---
"hephaestus": minor
---

The setting for how long a confirmed repository counts now stands with the other sync settings: `config.sync.repositoryConfirmationMaxAge` in the site values. It limits how long the last confirmation counts that a repository is public, or who can read it. Its old name was about public activity pages, which are gone. The default stays 48 hours.

**Operators:** if your site values contain `config.publicActivity`, move its value to `config.sync.repositoryConfirmationMaxAge` together with the upgrade, and delete `config.publicActivity`. The chart refuses the old key.
