---
"hephaestus": minor
---

A practice can now ask one to three questions about the work, in order, in its practice files or through an MCP client. Hephaestus asks each question on its own, checks each answer against the lines that it cites, and allows one second attempt for the whole practice. The first answer that is not yes decides the outcome, so a Not met names the question that the work misses. When an answer still fails its check, the review ends without a result for the practice and shows **Answer failed its check**. For a trial with an accepted outcome, the trial API and the MCP tool `get_practice_trial` return each answer with its summary and cited lines, under the same rules as the trial's problems. The web view of these answers follows in a later release. A practice that scans files or has its own script cannot ask questions. Practices without questions review as before. See [Ask questions](https://docs.hephaestus.build/user/practice-files#ask-questions).
