---
---

No user-visible change. Every place in the web app that decides what a workspace owner may do now asks the shared role check, and a lint rule keeps new code from comparing workspace roles by hand. Each decision stays the same for every known role.
