---
"hephaestus": patch
---

Some GitHub events describe a pull request only in part. Hephaestus now keeps that the pull request was merged, and how many commits, lines and files it changes. After a new push, these numbers can be unknown until Hephaestus reads the pull request again. A review leaves out a number that is not known, and no longer reads it as zero. A review of an event that an earlier version stored can still read such a zero. So can a review of a GitLab merge request that an earlier version stored with only a part of its numbers, until a sync reads that merge request again, for example after a change to it. The next GitHub syncs correct pull requests that were stored in part, and show their merges in the workspace activity. No action is necessary.
