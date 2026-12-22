#### 🔴 Stop every role before the connections change their form

- **When:** in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role, run the migration, then start every role on the new release.

This release stores the server address, the provider IDs and the webhooks of a connection in their own columns and tables.
The migration Job converts every connection by itself. You run no SQL.
It makes no call to GitHub, GitLab, Slack or Outline.

Do not keep a server of the previous release running after the migration.
It cannot read or change a connection, because the database refuses the old form.

**If the migration stops before its first step.** The migration first checks the stored connections.
If a connection has a value that the new form cannot hold, or two connections have the same webhook on the same server, it stops.
It has then changed nothing, and you do not have to restore a backup.

1. Start the previous release again.
   If the same window also upgraded PostgreSQL to 19, follow [Return to PostgreSQL 18](https://docs.hephaestus.build/admin/upgrade#return-to-postgresql-18) first.
2. List the connections in the application database with the query below. `rule` is the rule that the connection breaks.
3. Correct each listed connection: connect it again, or disconnect the one that is wrong.
4. Run the query again. When it returns no rows, start the upgrade again.
   If it still lists a connection that you disconnected, wait and run it again. This can take about a day.

The previous release keeps the webhook IDs of a disconnected connection until it has removed the webhooks at the provider.
If the provider does not confirm the removal, an hourly check deletes the IDs 24 hours after the disconnect.
Until then, a webhook ID that breaks a rule keeps the connection in the query, and the migration stops.

For this reason, also run the query at least two days before the window, while the previous release runs.
You then have the time to correct a connection and to wait.

**If the query still lists a disconnected connection after more than a day.** Of the stored settings, a disconnect deletes only the webhook IDs.
It does not correct a server address or another ID.

1. For Slack or Outline, connect the same Slack workspace or the same Outline server again. This stores its settings again.
2. Run the query again.
3. If it still lists the connection, do not start the upgrade. Keep the previous release running.
4. Report the rule, the provider and the version of the previous release to the maintainers. Do not send the IDs or the server address.

Do not change the connection by SQL.

```sql
WITH stored AS (
    SELECT c.id, c.workspace_id, c.kind, c.state, c.config,
           c.config ->> 'type' AS mode, c.config ->> 'serverUrl' AS server_url,
           c.config ->> 'webhookSubscriptionId' AS subscription, c.config ->> 'webhookRoute' AS route,
           CASE WHEN jsonb_typeof(c.config -> 'projectHooks') = 'array' THEN c.config -> 'projectHooks'
                ELSE '[]' END AS project_hooks
    FROM public.connection AS c
), broken AS (
    SELECT s.workspace_id, s.id AS connection_id, s.kind AS provider, rule.name AS rule
    FROM stored AS s
    CROSS JOIN LATERAL (VALUES
        ('the connection type belongs to the provider',
            CASE WHEN s.kind = 'GITHUB' THEN s.mode IN ('GITHUB_APP', 'GITHUB_PAT') ELSE s.mode = s.kind END),
        ('the server address is a URL with at most 512 characters, and only a provider with a server has one',
            CASE WHEN s.server_url IS NULL THEN true
                 WHEN btrim(s.server_url) = '' THEN s.kind IN ('GITHUB', 'GITLAB')
                 ELSE s.kind IN ('GITHUB', 'GITLAB', 'OUTLINE') AND length(s.server_url) <= 512
                      AND strpos(s.server_url, '://') > 1 END),
        ('no field of another provider is set',
            (s.kind = 'GITHUB' OR COALESCE(s.config ->> 'installationId', s.config ->> 'appId') IS NULL)
            AND (s.kind = 'GITLAB' OR COALESCE(s.config ->> 'gitlabGroupId', s.config ->> 'gitlabWebhookId',
                s.config ->> 'projectHooks', s.config ->> 'webhookOwnershipHash') IS NULL)
            AND (s.kind = 'SLACK' OR s.config ->> 'teamId' IS NULL)
            AND (s.kind = 'OUTLINE' OR COALESCE(s.subscription, s.route) IS NULL)),
        ('each provider ID is a positive number',
            COALESCE(s.config ->> 'installationId' ~ '^[1-9][0-9]{0,17}$', true)
            AND COALESCE(s.config ->> 'appId' ~ '^(0|[1-9][0-9]{0,17})$', true)
            AND COALESCE(s.config ->> 'gitlabWebhookId' ~ '^[1-9][0-9]{0,17}$', true)
            AND COALESCE(s.config ->> 'gitlabGroupId' ~ '^[1-9][0-9]{0,17}$', true)),
        ('an active Slack connection names its team',
            CASE WHEN s.config ->> 'teamId' IS NULL THEN s.kind <> 'SLACK' OR s.state <> 'ACTIVE'
                 ELSE btrim(s.config ->> 'teamId') <> '' AND length(s.config ->> 'teamId') <= 64 END),
        ('the GitLab webhooks are one group webhook or one webhook for each project',
            s.config ->> 'projectHooks' IS NULL
            OR (jsonb_typeof(s.config -> 'projectHooks') = 'array'
                AND (s.config ->> 'gitlabWebhookId' IS NULL OR s.project_hooks = '[]')
                AND NOT EXISTS (
                    SELECT FROM jsonb_array_elements(s.project_hooks) AS stored_hook(entry)
                    WHERE (CASE WHEN jsonb_typeof(entry) = 'object'
                                THEN entry ->> 'projectId' ~ '^[1-9][0-9]{0,17}$'
                                     AND entry ->> 'hookId' ~ '^[1-9][0-9]{0,17}$'
                                     AND entry - 'projectId' - 'hookId' = '{}' END) IS NOT TRUE)
                AND (SELECT count(*) = count(DISTINCT entry ->> 'projectId')
                     FROM jsonb_array_elements(s.project_hooks) AS stored_hook(entry)))),
        ('the ownership hash of the webhooks has at most 64 characters',
            COALESCE(length(s.config ->> 'webhookOwnershipHash') <= 64, true)),
        ('an Outline subscription has a server address, and its fields have 1 to 255 characters',
            (s.subscription IS NULL
                OR (s.server_url IS NOT NULL AND btrim(s.subscription) <> '' AND length(s.subscription) <= 255))
            AND (s.route IS NULL OR (btrim(s.route) <> '' AND length(s.route) <= 255)))
    ) AS rule(name, holds)
    WHERE rule.holds IS NOT TRUE
), held AS (
    SELECT c.workspace_id, c.id AS connection_id, c.kind AS provider,
           count(*) OVER (PARTITION BY c.kind, hook.native_id,
               split_part(lower(btrim(c.config ->> 'serverUrl')), '/', 1),
               split_part(lower(btrim(c.config ->> 'serverUrl')), '/', 3)) AS holders
    FROM public.connection AS c
    CROSS JOIN LATERAL (
        SELECT c.config ->> 'webhookSubscriptionId' AS native_id WHERE c.kind = 'OUTLINE'
        UNION ALL
        SELECT c.config ->> 'gitlabWebhookId' WHERE c.kind = 'GITLAB'
        UNION ALL
        SELECT stored_hook.entry ->> 'hookId'
        FROM jsonb_array_elements(CASE WHEN jsonb_typeof(c.config -> 'projectHooks') = 'array'
                                       THEN c.config -> 'projectHooks' ELSE '[]' END) AS stored_hook(entry)
        WHERE c.kind = 'GITLAB'
    ) AS hook
    WHERE hook.native_id IS NOT NULL AND strpos(c.config ->> 'serverUrl', '://') > 1
)
SELECT workspace_id, connection_id, provider, rule FROM broken
UNION
SELECT workspace_id, connection_id, provider, 'no other connection has the same webhook on the same server'
FROM held WHERE holders > 1
ORDER BY workspace_id, connection_id, rule;
```

**If the migration stops later and names connections.** The query cannot find three problems:

- A GitHub or GitLab connection has no server address.
- A server address is not a valid URL, but it looks like one.
- Two connections have the same webhook, and they write the address of the server in two ways.

The Job log then gives the connection IDs. It gives no address and no credential.

1. Restore the database from the restore point of this window.
2. Start the previous release.
3. Correct each listed connection, as above.
4. Start the upgrade again.

**To go back.** The previous release cannot read the new form. Restore the database from the restore point first.
[If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) has the steps. An image or Helm rollback does not undo the conversion.
