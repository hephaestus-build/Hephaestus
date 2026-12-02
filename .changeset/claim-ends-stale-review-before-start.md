---
"hephaestus": patch
---

An automatic practice review that could no longer give a result now ends before it starts, without preparing a sandbox or reading the work. This happens when the workspace's review settings changed while the review waited, or when the sources of every practice moved. Each practice records the same reason as before, so the next change to the work selects it again. Requested reviews are not affected. A review job that a server ends because its review already ended no longer records that the requester cancelled it.
