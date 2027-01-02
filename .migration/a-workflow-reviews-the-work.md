#### 🔴 Read the ended workflows of reviews

- **When:** in the window
- **Action:** Change your own dashboards and alerts to the metric `practice_review_workflows_ended_total`. Update the Figma plugin together with the server.

The bundled dashboards already use the new metric.

| Where | Before | After |
| --- | --- | --- |
| Prometheus metric | `practice_review_items_ended_total` | `practice_review_workflows_ended_total` |

An older Figma plugin cannot start a review on this server, because the plugin now reads the workflows of the workspace and not its practices.
