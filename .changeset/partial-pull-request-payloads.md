---
"hephaestus": patch
---

Some GitHub events describe a pull request only in part. Hephaestus now keeps that the pull request was merged, and how many commits, lines and files it changes. After a new push, these numbers can be unknown until Hephaestus reads the pull request again. A review leaves out a number that is not known, and no longer reads it as zero. The next GitHub syncs correct pull requests that were stored in part, and show their merges in the workspace activity. No action is necessary.
