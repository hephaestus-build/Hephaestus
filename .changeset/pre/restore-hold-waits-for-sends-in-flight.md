---
"hephaestus": patch
---

After a database restore, the restore barrier waits for sends already in progress. A send that the provider confirms is settled as delivered. Every other send that was in progress, including one that the barrier blocks, waits for the restore check. If the provider confirms that nothing arrived, the send can resume after the barrier lifts.
