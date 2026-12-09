---
"hephaestus": minor
---

Approve first has ended. No new draft waits for approval, and Hephaestus no longer lets you choose it. A scope that used Approve first is now Automatic. It keeps its results, its practice page feedback and its conversations. Its work copies stay off until an admin turns them on again, and Hephaestus posts nothing on the work until then. Each draft that still waited for approval was closed and never posted. A copy that started its write keeps its receipt and correction, and past approval decisions stay as history.

A practice can post on the work through its own Automatic mode, or through its group's. It stops posting after the upgrade when the workspace used Approve first or never chose a default, or when its group used Approve first. The workspace switch decides first, and the safe result is that nothing posts until an admin turns on **Post on the work** for the workspace, and for a group that used Approve first. The migration guide has a query that counts these practices.

A catalog practice that an admin adds follows the workspace mode, or its group's. It no longer starts as Approve first. The MCP tools that set a feedback mode take an optional `workCopyEnabled` argument, and the practice and review settings that they return show it.

An admin turns work copies back on with the **Post on the work** switch under **Administration → Practices → Review settings → Feedback mode**. The workspace, each practice group and each practice have one. A practice or a group can only turn it off for itself, and cannot turn on what the workspace turned off.

**Operators:** This is a stopped upgrade. Take a verified database backup, stop every role, run the migration, then start all roles on the new release. See *Stop every role: Approve first ends and unsent drafts close* in the migration guide.
