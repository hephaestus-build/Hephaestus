---
"hephaestus": minor
---

Paid model calls now wait until an admin chooses the budget that pays for them. Reviews wait, and Hephaestus tells you in a conversation who can choose the budget. An instance admin chooses the shared-model budget. A workspace admin chooses the provider cap. Models with no metered API cost and **Test tool choice** still work.

The upgrade keeps existing choices and gives each empty budget **No limit (not chosen by a person)**. The instance default applies only to new workspaces. During a rolling upgrade, the previous release can create a workspace after the migration. Paid calls on any budget that still shows **Not chosen** wait for an admin to choose it.
