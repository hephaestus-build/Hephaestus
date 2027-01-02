---
"hephaestus": patch
---

The upgrade stops all changes to reviews for a short time while two of its steps change the review tables. During the second step, reviews also cannot be opened. Each step waits at most 5 seconds for each table that it locks. The first step locks three tables and the second step four, so together they wait at most 35 seconds. If a step cannot lock a table in that time, it stops and changes nothing. Earlier steps of the same upgrade stay.
