---
"hephaestus": patch
---

When you ask Hephaestus in a Slack channel or in a comment, it now knows what others wrote at the top level and which other threads have news. Each thread is a conversation of its own, so questions in two threads do not wait for each other. Hephaestus answers where you asked, or in another thread of the same place. It writes at the top level only if you asked there or if you ask it to tell everybody. It also knows what it said itself in the other threads. If somebody edits or deletes a message that Hephaestus heard, its next answer there no longer uses the old words. In Outline and Slack, an edit or a deletion that the tool did not report counts only after the next sync finds it. If the tool where you asked gives no answer for a while, Hephaestus waits for up to ten minutes. Then it answers without what it can no longer check, and says so if the answer needs it. If it cannot read your question itself, it tries for up to 24 hours and then does not answer.
