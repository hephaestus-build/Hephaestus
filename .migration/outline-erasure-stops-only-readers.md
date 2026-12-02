#### 🔴 Stop every role before Outline erasures stop only their readers

- **When:** in the window
- **Action:** Scale every server role to zero, then start the new release.

An Outline document that is deleted, or whose collection is removed, now stops only the answers that read it. A newer server refuses to hand out a document that was deleted while it was read. An older server does not check this. If both run at once, an answer on the older server could read the deleted document while the newer server leaves it running.
