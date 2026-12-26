---
"hephaestus": patch
---

When GitHub or GitLab names an erased person beside a commit email, a commit stays as it is if it links that email to another person who has it on their stored profile. If GitHub names the erased person as a co-author of that commit, its message and file list still go. The job that corrects commit links now takes its database locks in the same order as an erasure.
