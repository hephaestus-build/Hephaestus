---
"hephaestus": patch
---

After a database restore, the restore barrier waits for sends already in progress. Hephaestus records confirmed deliveries. If the barrier blocks a send, Hephaestus checks with the provider when possible. If the provider confirms that nothing arrived, the send can resume after the barrier lifts.
