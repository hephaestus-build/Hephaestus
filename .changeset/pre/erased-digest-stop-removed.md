---
---

No user-visible change. The server no longer carries the code that stopped a queued weekly digest when its stimulus was erased. The weekly digest retirement migration already stops every queued or running digest and ends its run, and no release creates a new one. Removing that code also removes the one place where an erasure locked a conversation turn after the conversation, which could deadlock with a message delete.
