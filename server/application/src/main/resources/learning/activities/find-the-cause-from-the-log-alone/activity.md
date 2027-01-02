---
name: Find the cause from the log alone
summary: Cause a failure, close your editor, and try to explain it with nothing but the log.
done-when: From the log alone, you could say what failed, for which item and why, or you know what’s missing.
minutes: 15
---

1. On your own computer and with test data, cause a failure in the part you’re working on.
2. Close the editor and open only the log.
3. Answer three questions: what failed, for which order, file or user, and what was the reason?
4. Note what you were missing. Often it’s the operation, a number that identifies the item, or the kind of error.
5. Before you log an error as it is, look at what its text can hold. A password, a token or a personal detail doesn’t belong in the log.
6. Add what was missing, cause the failure again, and read the new lines.

Look at the level, too. Does an error really need someone to act?
