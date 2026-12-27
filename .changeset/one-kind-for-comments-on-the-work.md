---
"hephaestus": minor
---

The posts, edits and removals of Hephaestus's comments on the work now have one kind of message in the outbox.

**Operators:** Stop every role for the upgrade. The migration changes the kind of the stored comment messages in the table `agent_action` and adds the column `operation`. It sends nothing and deletes nothing. A server of the previous release cannot send comments on the work after the migration. If your own dashboards, alert rules or SQL name `DELIVER_FEEDBACK`, `EDIT_FEEDBACK` or `RETRACT_FEEDBACK`, change them after the upgrade. The alerts `HephaestusOutboxFailing`, `HephaestusOutboxStalled`, `HephaestusOutboxUncertain` and `HephaestusOutboxWaitingLong` now treat posts, edits and removals as one kind.

**API clients:** The list of sends that wait for a check after a restore no longer returns the kinds `DELIVER_FEEDBACK`, `EDIT_FEEDBACK` and `RETRACT_FEEDBACK`. These sends now have the kind `WORK_COMMENT`, and the new field `operation` says what they do. The `action` of a feedback send can now have values that the examples do not name, and `operation` too: accept other values.
