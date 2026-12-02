---
"hephaestus": minor
---

A new setting, `PAGE_TOOLS` (`config.pageTools` in the Helm chart), is off by default. Leave it off: it is not ready for use. When it is on, each person who has an AI choice other than No AI sees **Browser assistant** in their user settings, in a browser that offers its assistant page tools. If they turn it on, that assistant can read Hephaestus pages, fill in fields and open pages, but the person still presses every button that saves. API clients: `GET /api/user/features` now also returns `PAGE_TOOLS`.
