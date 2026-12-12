---
"hephaestus": patch
---

Pull request reviews of an active repository no longer start failing about a day after the server starts. The repository size limit now counts only the files and history that the review reads, not everything that the server's copy of the repository has collected. A repository that is really over the limit now stops its review at once, with the repository named in the server log, and no longer takes up to nine attempts.
