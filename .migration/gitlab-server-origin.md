#### 🔴 Check GitLab server addresses before the upgrade

- **When:** before the window, in the window
- **Action:** Check the GitLab addresses below. Stop the old servers and take a database backup before the upgrade.

Use one GitLab instance per install. Check `GITLAB_DEFAULT_SERVER_URL`, its fallback `GITLAB_OAUTH_BASE_URL` and the Helm value `config.gitlab.oauthBaseUrl`. Use the host and optional port, for example `https://gitlab.example.com:8443`. A final slash is valid. Give the migration the same address as the server when connections need a default.

Run this read-only check on the database before the upgrade. It returns row IDs without credentials.

```sql
SELECT 'connection' AS source, id FROM connection
WHERE kind = 'GITLAB' AND config ->> 'serverUrl' !~* '^https://[^/?#@]+/?$'
UNION ALL
SELECT 'identity_provider', id FROM identity_provider
WHERE type = 'GITLAB' AND server_url !~* '^https://[^/?#@]+/?$'
UNION ALL
SELECT 'login_provider', id FROM login_provider
WHERE type = 'GITLAB' AND base_url !~* '^https://[^/?#@]+/?$';
```

If the query returns rows, stop the upgrade. Verify which GitLab instance owns each row before you correct its address. Never remove a path to combine two instances. Use a separate install for each instance.

The upgrade uses stored GitLab group IDs to correct personal workspaces that have only a GitLab connection. It keeps workspaces with a GitHub connection or an erased name unchanged. It does not contact GitLab. To undo a correction, restore the backup.
