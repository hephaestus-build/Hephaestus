---
"hephaestus": minor
---

The practice review overview and review time now count whole days in UTC. They withhold figures based on 1 to 4 reviews. They can also withhold totals when a part is withheld in the same view. A withheld group omits all its counts, including 0. Queued and running reviews and long waits show their exact counts. The review timing tool for MCP clients follows the same rule.

Delivery breakdowns wait for the selected range's overview. The review time card explains when a time or stage breakdown is withheld.

API clients: on `/practices/reviews/overview` and `/practices/reviews/timing`, `from` and `to` come back widened to whole UTC days, and counts, medians, and percentiles can be `null`. The overview no longer takes `zone`: its days, weeks, and months are in UTC.
