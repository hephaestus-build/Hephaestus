#### 🔴 Stop every role before the names of connections change

- **When:** before the window, in the window
- **Action:** Before the window, run the query below. It must return no row. In the window, follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

The migration gives tables, columns and stored values of connections the words that the app uses. You run no SQL to change them.
No connection ends, and no credential is read or written.
A server of the previous release does not know the new names, so it cannot work on the new database.

If you have your own reports or scripts on the database, change these names in them:

| Before                                                            | After                                                                                                    |
| ----------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------- |
| Table `provider_resource_repair`                                  | `provider_resource_operation`                                                                            |
| Table `connection_provider_repair`                                | `provider_resource_operation_owner`                                                                      |
| Table `github_installation_request`, column `account_kind`        | `github_installation`, column `account_type`                                                             |
| `connection_provider_repair.repair_id`                            | `operation_id`. The column `id` is gone: `workspace_id`, `connection_id` and `operation_id` are the key. |
| `provider_resource_repair.observed_team_id`                       | Gone. The rows with `resource_type` `OAUTH_EXCHANGE`, which used it, are deleted.                        |
| `provider_resource_repair.observed_bot_user_id`                   | Gone. The rows with `resource_type` `OAUTH_EXCHANGE`, which used it, are deleted.                        |
| `provider_resource_repair.observed_token_fingerprint`             | Gone. The rows with `resource_type` `OAUTH_EXCHANGE`, which used it, are deleted.                        |
| `connection.instance_key`                                         | `github_installation_id`, `gitlab_group_id` or `provider_team_id` of the same row                        |
| `connection.state = 'UNINSTALLED'`                                | `connection.state = 'DISCONNECTED'`, also in `connection_audit`                                          |
| `connection.credentials_rotation_failed_at`                       | `credentials_reencryption_failed_at`                                                                     |
| `connection.attention_revision`                                   | `problems_revision`                                                                                      |
| `connection.provider_teardown_requested_at`                       | `provider_resource_cleanup_requested_at`                                                                 |
| `connection.provider_repair_capture_generation`                   | `provider_resource_cleanup_recorded_for_generation`                                                      |
| `orgLogin` in `connection.config`                                 | Gone. `display_name` holds the name of the GitHub account.                                               |
| `identity.team_key`, `identity_restriction.team_key`              | `provider_team_id`                                                                                       |
| `workspace.paused_by_admin_at`, `workspace.paused_by_provider_at` | `suspended_by_admin_at`. The column of the provider is gone: the connection holds the suspension.        |

The new column `connection.credentials_associated_data` holds the text that a stored credential is encrypted with.
Never change it. The credential then becomes unreadable.

**Before the window**, run this query in the application database. It works on the previous release and changes nothing:

```sql
WITH stored AS (
    SELECT c.workspace_id, c.id AS connection_id, c.kind AS provider, c.state,
           COALESCE(c.config ->> 'mode', c.config ->> 'type') AS mode,
           to_jsonb(c) ->> 'instance_key' AS stored_key,
           CASE c.kind
               WHEN 'GITHUB' THEN COALESCE(to_jsonb(c) ->> 'github_installation_id', c.config ->> 'installationId')
               WHEN 'SLACK' THEN COALESCE(to_jsonb(c) ->> 'provider_team_id', to_jsonb(c) ->> 'slack_team_id', c.config ->> 'teamId')
               WHEN 'OUTLINE' THEN to_jsonb(c) ->> 'provider_team_id' END AS stored_id
    FROM public.connection AS c
), account AS (
    SELECT s.*, CASE WHEN s.mode = 'GITHUB_PAT' THEN 'token'
                     WHEN s.mode IN ('GITHUB_APP', 'SLACK', 'OUTLINE')
                     THEN COALESCE(s.stored_id, NULLIF(btrim(s.stored_key), '')) END AS account_id
    FROM stored AS s
), counted AS (
    SELECT a.*, count(*) OVER (PARTITION BY a.workspace_id, a.mode, a.account_id) AS holders FROM account AS a
), broken AS (
    SELECT c.workspace_id, c.connection_id, c.provider, rule.name AS rule
    FROM counted AS c
    CROSS JOIN LATERAL (VALUES
        ('the connection names one account at the provider',
            c.mode NOT IN ('GITHUB_APP', 'SLACK') OR c.stored_key IS NULL OR c.stored_id IS NULL
            OR c.stored_key = c.stored_id),
        ('the installation of the GitHub App is a number',
            c.mode <> 'GITHUB_APP' OR c.account_id IS NULL OR c.account_id ~ '^[1-9][0-9]{0,17}$'),
        ('an active Outline connection names its team',
            c.mode <> 'OUTLINE' OR c.state <> 'ACTIVE' OR c.account_id IS NOT NULL),
        ('the workspace has one connection for each account', c.account_id IS NULL OR c.holders = 1)
    ) AS rule(name, holds)
    WHERE rule.holds IS NOT TRUE
)
SELECT * FROM broken ORDER BY 1,2;
```

The server never writes such a row, so the query usually returns nothing.
If it returns a row, do not upgrade. [Open an issue](https://github.com/ls1intum/Hephaestus/issues) with the `provider` and the `rule` of each row, and leave out the other columns.
The migration checks the same rules before its first step. If one does not hold, it stops and leaves the database as it was. You can start the previous release again without a restore.

To go back to the previous release after the migration, first restore the database from the restore point of this window.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not bring the old names back.
