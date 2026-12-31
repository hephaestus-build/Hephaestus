#### 🔴 Stop every role before the tables of Slack and Outline move

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration moves the tables of Slack and Outline from the schema `public` to the schemas `slack` and `outline`.
It gives them shorter names. You run no SQL to change them.
The move changes the catalog only, and it copies no row.
The columns, constraints, indexes, policies and rights of each table stay as they are.
A server of the previous release does not know the new names, so it cannot work on the new database.

If you have your own reports or scripts on the database, change these names in them:

| Before                                | After                          |
| ------------------------------------- | ------------------------------ |
| `public.slack_monitored_channel`      | `slack.channel`                |
| `public.slack_thread`                 | `slack.thread`                 |
| `public.slack_message`                | `slack.message`                |
| `public.slack_channel_consent_event`  | `slack.channel_consent_event`  |
| `public.slack_participant_consent`    | `slack.participant_consent`    |
| `public.slack_channel_member`         | `slack.channel_member`         |
| `public.slack_personal_context_grant` | `slack.personal_context_grant` |
| `public.outline_collection`           | `outline.collection`           |
| `public.outline_document`             | `outline.document`             |

The sequence of each ID column moves with its table. It loses the same prefix: `public.slack_message_id_seq` becomes `slack.message_id_seq`.
A role that reads these tables with a search path of `public` only must name the schema.
A role of your own that reads them also needs `USAGE` on the schemas `slack` and `outline`.

The role `hephaestus_app` gets `USAGE` on both schemas, and it cannot create objects in them.

Exports, receipts and the recovery journal keep the names that they used before, such as `slack_message`.

To go back to the previous release after the migration, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not bring the old names back.
