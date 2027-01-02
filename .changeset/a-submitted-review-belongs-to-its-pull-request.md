---
"hephaestus": minor
---

A review that someone submits on GitHub now belongs to its pull request. Hephaestus lists and opens the pull request, and no longer shows the review as work of its own.

- A practice about the reviewer now uses the kind **Pull request** and the event **Review submitted**. The three practices about reviews that Hephaestus ships do so.
- Each submitted review still starts its own Hephaestus review, also when two people review the same commit or one person reviews it twice. It is only about the person who submitted it.
- When you request a Hephaestus review of a pull request, the practices about the reviewer now run too, for each person who submitted a review.
- If the author of a pull request chose **No AI**, Hephaestus no longer reads the reviews on it either.
- The events of a practice now wrap on a narrow screen, so none is cut off.
