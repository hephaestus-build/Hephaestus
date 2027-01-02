---
---

The adapter of a connected tool now decides whether the tool has a shared webhook address and a callback address. Connected tools behave as before. Where Slack is turned off, its webhook address answers 404 instead of 501, and its callback address says that Slack is not available.
