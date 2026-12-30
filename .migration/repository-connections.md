#### 🔴 Stop every role before the upgrade binds repositories to connections

- **When:** before the window, in the window, after the upgrade
- **Action:** Check the membership and Slack counts. Stop every role. Verify the database backup before the migration. Check the repository selection after the next sync.

**CAUTION** The migration removes repository monitors with no clear owner.
It also removes their branch filters, generated file filters and retry records.
It marks imports with no clear owner as removed and clears their event evidence.
Activity records with no clear owner stay in the database without a connection.
The migration also clears unused receipts for stopped repositories with no confirmed connection.
It discards Slack choices for permanently erased identities and permissions to use messages where the workspace has no recorded Slack team.
It replaces the previous workspace login with the confirmed organization login and drops organization links for purged workspaces.
Only the backup can restore these records, the original filters, the import status and the event evidence.

Before the window, run this query on 1.0.0-rc.31 with a database role that can read all workspaces.
Resolve suspended connections first.
If your GitLab server uses an IPv6 address, use the same host name or normalized address in the connection and the provider record before you upgrade.
Write all eight groups without leading zeros, as in `https://[2606:4700:4700:0:0:0:0:1111]:8443`.

```sql
WITH sources AS (
 SELECT c.workspace_id,c.kind,c.state,(c.config->>'gitlabGroupId')::bigint AS gitlab_group_id,
   coalesce((c.config->>'installationId')::bigint,
     CASE WHEN c.config->>'type'='GITHUB_APP' AND c.instance_key ~ '^[1-9][0-9]{0,17}$' THEN c.instance_key::bigint END) AS github_installation_id,
   p.id AS provider_id
 FROM public.connection c LEFT JOIN public.identity_provider p ON p.type=c.kind AND p.server_url=c.config->>'serverUrl'
 AND lower(rtrim(p.server_url,'/')) ~ '^[a-z][a-z0-9+.-]*://[^/?#@]+$'
 WHERE c.kind IN ('GITHUB','GITLAB') AND (c.state<>'PENDING'
    OR EXISTS (SELECT 1 FROM public.connection_audit WHERE connection_id=c.id)
    OR EXISTS (SELECT 1 FROM public.connection_provider_repair WHERE connection_id=c.id)
    OR EXISTS (SELECT 1 FROM public.sync_job WHERE connection_id=c.id))
), rosters AS (
 SELECT w.id, s.state, EXISTS (
   SELECT 1 FROM public.organization o WHERE o.id=w.organization_id AND o.provider_id=s.provider_id
   AND btrim(o.login)<>'' AND ((s.kind='GITLAB' AND o.native_id=s.gitlab_group_id)
    OR (s.kind='GITHUB' AND EXISTS (SELECT 1 FROM public.github_installation_request g WHERE g.workspace_id=s.workspace_id
          AND g.installation_id=s.github_installation_id AND g.status='ADOPTED'
          AND g.account_kind='ORGANIZATION' AND g.account_id=o.native_id)))) AS proven
 FROM public.workspace w JOIN sources s ON s.workspace_id=w.id
 WHERE w.account_type='ORG' AND w.status<>'PURGED'
), unproven AS (
 SELECT id FROM rosters WHERE state='ACTIVE' AND NOT proven
)
SELECT (SELECT count(*) FROM (SELECT workspace_id FROM sources WHERE state='ACTIVE' GROUP BY workspace_id HAVING count(*)>1) extra) AS multiple_active,
 (SELECT count(*) FROM public.slack_participant_consent p WHERE p.ingestion_opted_out AND NOT EXISTS (
    SELECT 1 FROM public.connection c WHERE c.workspace_id=p.workspace_id AND c.kind='SLACK' AND (c.config->>'teamId' IS NOT NULL OR btrim(c.instance_key)<>'')
    AND (c.state<>'PENDING' OR EXISTS (SELECT 1 FROM public.connection_audit WHERE connection_id=c.id)
      OR EXISTS (SELECT 1 FROM public.connection_provider_repair WHERE connection_id=c.id)
      OR EXISTS (SELECT 1 FROM public.sync_job WHERE connection_id=c.id)))) AS unbound_refusals,
 count(DISTINCT m.workspace_id) AS affected_workspaces, count(*) AS standing_grants,
 (SELECT count(*) FROM (SELECT id FROM rosters GROUP BY id
    HAVING NOT bool_or(state='ACTIVE') AND count(*) FILTER (WHERE proven)<>1) disconnected) AS disconnected_unconfirmed
 FROM public.membership m WHERE m.left_at IS NULL AND m.role_source='PROVIDER' AND m.workspace_id IN (SELECT id FROM unproven);
```

The first four counts must be zero.
The upgrade can proceed if `disconnected_unconfirmed` is positive.
In those workspaces, the admin must manage members by hand or reconnect the source and verify who has access.
If `multiple_active` is positive, check the unique index for the active source in the previous release.
If `unbound_refusals` is positive, reconnect the original Slack team in the previous release.
If `standing_grants` is positive, replace the final query from `SELECT (SELECT count(*)` to the end with this query.

```sql
SELECT w.slug, m.account_id, m.role
FROM public.membership m JOIN public.workspace w ON w.id=m.workspace_id
WHERE m.left_at IS NULL AND m.role_source='PROVIDER' AND w.id IN (SELECT id FROM unproven);
```

Ask each affected workspace owner to review the list in the previous release.
A GitHub token in that release has no stored account ID to confirm which organization supplies the member list.
Remove members who no longer have access.
For a member who must keep access, use `assignMemberRole` with the current role.
This sets the role in Hephaestus without a temporary promotion.
A sync can restore a removed member if the provider still lists that person.

1. Record the selected repositories, exclusions and filters for each workspace.
2. Stop every role. Run the counts again. If any of the first four counts is positive, start the previous release and correct the problem.
3. Back up the database.
4. Verify that you can restore the backup.
5. Run the migration.
6. Compare the counts in the migration log with your records.
7. Start the new release.
8. After the next sync, check the selected repositories and filters.

The migration clears all repository reader lists and resets sync progress.
Work stays hidden until the provider confirms access again.

The upgrade does not import historical pipeline jobs or test reports.
Hephaestus reads the jobs and test summary of the current GitLab pipeline when it syncs a merge request or processes a pipeline event.
A GitLab token without access to the jobs can still receive the pipeline status.
A file comparison needs both commits in the local repository mirror.

A Slack connection gets its site address when you connect it or authorize it again.
Earlier FigJam submissions keep the selection that the plugin sent.
Submit a new selection with the updated plugin to include element positions.
A disconnected source can keep its monitors without granting access.
If several connections could own a selection, automatic discovery stays restricted.
An exclusion with no clear owner still applies to each possible owner.

Only a confirmed organization can supply workspace members.
If the migration cannot confirm the source of the member list, it closes the join link that the previous release blocked.
A workspace admin can create a new link.
The migration keeps delivery receipts to prevent a webhook from running twice.

The migration applies each Slack message preference to the same user ID on each recorded Slack team of the workspace.
It includes disconnected teams and skips identities with a permanent erasure.
It covers only recorded teams.
Hephaestus no longer uses messages sent at or before the latest choice.
For a channel with no confirmed connection, remove the channel and erase its messages before you set it up again.

To go back, stop every role and restore the verified backup.
