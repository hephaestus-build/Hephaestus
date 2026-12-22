#### 🔴 Stop every role before connections get their final names

- **When:** before the window for your own dashboards, alert rules and scripts. In the window for the rest.
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration Job changes the tables, the columns and the saved events by itself. You run no SQL.

If you have your own dashboards, alert rules or scripts, change these names in them:

| Before                                                                    | Now                                                                                |
| ------------------------------------------------------------------------- | ---------------------------------------------------------------------------------- |
| `integration_consumer_poison_total`                                       | `integration_inbox_dead_letters_total`                                             |
| `integration_consumer_inbox_*`                                            | `integration_inbox_*`                                                              |
| `integration_consumer_*`                                                  | `integration_inbox_*`                                                              |
| `integration_message_*`                                                   | `integration_event_*`                                                              |
| `integration_provider_repair_*`                                           | `integration_provider_resource_cleanup_*`                                          |
| Alert `HephaestusConsumerPoison`                                          | `HephaestusInboxDeadLetter`                                                        |
| Alert `HephaestusConsumerHandlerTimedOut`                                 | `HephaestusInboxHandlerTimedOut`                                                   |
| Alert `HephaestusConsumerRetryStalled`                                    | `HephaestusInboxRetryStalled`                                                      |
| Alert `HephaestusProviderRemovalNeedsConfirmation`                        | `HephaestusProviderResourceCleanupNeedsConfirmation`                               |
| Page **Provider removals** under **Instance administration**              | **Provider resource cleanup**                                                      |
| Health component `integrationConsumer`                                    | `inbox`                                                                            |
| `/admin/integration/dead-letters`                                         | `/admin/dead-letters`                                                              |
| `/workspaces/{workspaceSlug}/integrations/dead-letters`                   | `/workspaces/{workspaceSlug}/dead-letters`                                         |
| `/admin/provider-resource-repairs`                                        | `/admin/provider-resource-cleanup`                                                 |
| `/workspaces/{workspaceSlug}/connections/{connectionId}/provider-repairs` | `/workspaces/{workspaceSlug}/connections/{connectionId}/provider-resource-cleanup` |
| `/workspaces/gitlab/preflight`                                            | `/workspaces/gitlab/token-validation`                                              |
| `GET /workspaces/{workspaceSlug}/connections/outline/token`               | `GET /workspaces/{workspaceSlug}/connections/outline/api-key`                      |
| `teamId` of an identity in `POST /admin/person-data/preview`              | `providerTeamId`                                                                   |
| `event.name` of a log record: `integration.message.*`                     | `integration.event.*`                                                              |

To replace an Outline API key, send `PUT /workspaces/{workspaceSlug}/connections/{connectionId}/token`.
The server ignores a field that it does not know. With `teamId`, a request for an Outline person runs without the team.
The record `integration.event.captured` tells you that an event became a dead letter. Change each log alert on the old name.

Fields of the API changed too. The API description of this release has the names.
Logger names and the value of `error.type` in metrics change with the classes. A log search or a log level setting with an old name no longer matches.

If the new release does not start, keep every role stopped, correct the cause and start it again. The renames can stay.
To go back to the previous release, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not undo the renames.
