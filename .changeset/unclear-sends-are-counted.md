---
"hephaestus": minor
---

The text of an action whose outcome in a connected tool is unknown is now deleted when the action ends, not after 30 days. The API routes that listed these actions and looked one up again are gone. The new metric `action_integration_uncertain_total` counts them by tool and kind of action. A comment whose sending nobody could confirm no longer says that Hephaestus sent it.
