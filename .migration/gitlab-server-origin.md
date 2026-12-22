#### 🔴 Stop every role before the GitLab workspace check

- **When:** before the window, in the window
- **Action:** Check the GitLab addresses below. Stop every role and take a database backup before the upgrade.

Use one GitLab instance for all workspaces in an install. Other GitLab login providers can only sign people in. Check `GITLAB_DEFAULT_SERVER_URL`, its fallback `GITLAB_OAUTH_BASE_URL` and the Helm value `config.gitlab.oauthBaseUrl`. Use the host and optional port, for example `https://gitlab.example.com:8443`. A final slash is valid. Give the migration the same address as the server when connections need a default.

Run this read-only check on the database before the upgrade. It returns row IDs without credentials.

```sql
SELECT 'connection' AS source, id FROM connection
WHERE kind = 'GITLAB' AND NULLIF(btrim(config ->> 'serverUrl'), '') !~* '^https://[^/?#@]+/?$'
UNION ALL
SELECT 'identity_provider', id FROM identity_provider
WHERE type = 'GITLAB' AND server_url !~* '^https://[^/?#@]+/?$'
UNION ALL
SELECT 'login_provider', id FROM login_provider
WHERE type = 'GITLAB' AND base_url !~* '^https://[^/?#@]+/?$';
```

If the query returns rows, stop the upgrade. Verify which GitLab instance owns each row. Check the original GitLab application and group IDs against the installation records. If a root row already exists, keep both provider IDs. Do not remove the path, merge the rows or delete either ID. The root address must stay unique. If two paths name different instances, use separate installs.

Even if only one row has a path and no root row exists, keep the current release and the backup. Ask the [Hephaestus maintainers](https://github.com/hephaestus-build/Hephaestus/issues) for a repair that preserves the identity links. Give the release version, the table names and the number of affected rows. Keep addresses, IDs and credentials private.

Follow the [stopped upgrade procedure](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades).

The upgrade uses stored GitLab group IDs to correct personal workspaces that have a GitLab connection and no GitHub connection. It keeps workspaces with a GitHub connection or an erased name unchanged. It does not contact GitLab. To undo a correction, restore the backup.
