---
"hephaestus": minor
---

Paid model calls now wait until an admin chooses the budget that pays for them. Reviews wait, and Hephaestus tells you in a conversation who can choose the budget. An instance admin chooses the shared-model budget. A workspace admin chooses the provider cap. Models with no metered API cost and **Test tool choice** still work.

The instance default applies only to new workspaces. Paid calls on any budget that still shows **Not chosen** wait for an admin to choose it.
