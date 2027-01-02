---
"hephaestus": patch
---

When Hephaestus syncs the labels, milestones, teams, organization members and issue types of GitHub, it removes a stored one only after a complete list that omits it. It checks by GitHub ID that the list belongs to the same repository or organization, also when the list has more than one page. A page that does not say whether more pages follow does not count as the end of the list.
