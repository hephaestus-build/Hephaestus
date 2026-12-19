---
"hephaestus": patch
---

Hephaestus can now read back its own line notes on GitLab. Before, GitLab's two interfaces wrote the time of one note in two ways, and Hephaestus took that for a change to the note. It also refused a note on an unchanged line. So it could not confirm a posted line note, and it never corrected feedback that had one. Withdrawing feedback does not use this check and worked. When GitLab feedback cannot be read back, the server log now says why.
