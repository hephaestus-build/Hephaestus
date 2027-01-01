---
"hephaestus": minor
---

If a server stops during a GitHub sync, another server can continue the same sync.
A repository that you add during a sync gets its first read after that sync.
Each server runs up to two GitHub syncs at a time. If both wait for GitHub's rate limit to reset, other GitHub syncs on that server wait until a worker is free. Each rate-limit wait can take up to 75 minutes. A sync can wait more than once.
The next sync starts a new run.
