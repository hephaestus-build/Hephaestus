#### 🔴 Change the names of failed events in your dashboards and scripts

- **When:** before the window
- **Action:** Change these names in your own dashboards, alert rules and scripts.

| Before                                                     | Now                                         |
| ---------------------------------------------------------- | ------------------------------------------- |
| `integration_consumer_poison_total`                        | `integration_inbox_failed_events_total`     |
| Alert `HephaestusConsumerPoison`                           | `HephaestusInboxFailedEvent`                |
| `event.name` of a log record: `integration.message.failed` | `integration.event.attempt_failed`          |
| `/admin/integration/dead-letters`                          | `/admin/failed-events`                      |
| `/workspaces/{workspaceSlug}/integrations/dead-letters`    | `/workspaces/{workspaceSlug}/failed-events` |
| Detail of an audit record of a replay: `deadLetterId`      | `failedEventId`                             |

A failed event is an event that Hephaestus stopped trying to handle. Its earlier name was dead letter.
The record `integration.event.attempt_failed` reports one failed attempt, also when a retry follows. For a failed event, use `integration.event.captured`.
Audit records from before the upgrade keep `deadLetterId`.
The alert has the label `provider` instead of `kind`.
