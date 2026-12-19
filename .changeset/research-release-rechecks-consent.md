---
"hephaestus": patch
---

Two fixes for a person who withdraws research consent while an export is built:

- The count of feedback left out of a dataset now counts only feedback for the dataset's participants. The receipt calls it "Participants’ feedback left out". Before, it could also count the feedback of a person who withdrew research consent while the export was built.
- A review's scope in the dataset can say that every developer it names allowed research use. If one of them withdraws while the export is built, Hephaestus now refuses the export as a consent change, and you can export again.
