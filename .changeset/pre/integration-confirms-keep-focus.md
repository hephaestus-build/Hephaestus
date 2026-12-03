---
"hephaestus": patch
---

On a workspace's integration pages, a keyboard or screen reader admin no longer loses their place after a confirmation:
- **Disconnect GitLab**, **Disconnect Slack** and **Disconnect Outline** keep focus on the button while the disconnect runs. Then focus moves to the card where you connect again.
- **Remove and erase** for an Outline collection or a Slack channel keeps focus on the button while the removal runs. Then focus moves to the **Mirrored collections** or **Slack channel monitoring** heading.

Before, focus fell back to the start of the page.
