---
"hephaestus": patch
---

A GitHub sync now also reads the commit lists of pull requests that changed. So Hephaestus also gets the commits of a pull request that was closed without a merge, came from a fork, or lost its branch. Older pull requests that an event sent to a review get their missing commits in the same way. A pull request that a stopped sync leaves out gets them in a later sync or when it changes again. GitHub lists at most 250 commits of a pull request, so a longer one stays without its list. No review starts because of it.
