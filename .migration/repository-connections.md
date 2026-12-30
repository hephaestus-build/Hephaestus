#### 🔴 Stop every role for the repository and event migrations

- **When:** before the window, in the window, after the upgrade
- **Action:** Check the membership, Slack and result counts. Stop every role. Verify the database backup before the migration. Check the repository selection after the next sync.

**CAUTION** The migration removes repository monitors with no clear owner.
It also removes their branch filters, generated file filters and retry records.
It marks imports with no clear owner as removed and clears their event evidence.
For these imports, the migration keeps the practice, decision, date and person.
It clears the result text, evidence and problem descriptions.
It keeps feedback, marks and the reasons that people gave for their marks.
If a review job covered only these imports and produced an affected result, the migration clears the output and the list of unread issues.
For a finished job of this kind, it also clears the stored work, inputs and steps.
Jobs that also covered other work keep their copies until normal cleanup.
Trial reports stay in the database.
The log of the migration Job shows the number of affected results.
Activity records with no clear owner stay in the database without a connection.
The migration also clears unused receipts for stopped repositories with no confirmed connection.
It discards Slack choices for permanently erased identities and permissions to use messages where the workspace has no recorded Slack team.
It replaces the previous workspace login with the confirmed organization login and drops organization links for purged workspaces.
Only the backup can restore these records, the original filters, the import status, the evidence and the result text.

Before the window, run this query on 1.0.0-rc.31 with a database role that can read all workspaces.
Resolve suspended connections first.
Check the server addresses before you rely on the counts.
If your GitLab server uses an IPv6 address, use the same host name or normalized address in the connection and the provider record before you upgrade.
Write all eight groups without leading zeros, as in `https://[2606:4700:4700:0:0:0:0:1111]:8443`.

```sql
WITH sources AS (
 SELECT c.workspace_id,c.kind,c.state,(c.config->>'gitlabGroupId')::bigint AS gitlab_group_id,
   coalesce((c.config->>'installationId')::bigint,
     CASE WHEN c.config->>'type'='GITHUB_APP' AND c.instance_key ~ '^[1-9][0-9]{0,17}$' THEN c.instance_key::bigint END) AS github_installation_id,
   p.id AS provider_id
 FROM public.connection c LEFT JOIN public.identity_provider p ON p.type=c.kind AND p.server_url=c.config->>'serverUrl'
 AND lower(rtrim(p.server_url,'/')) ~ '^[a-z][a-z0-9+.-]*://([a-z0-9.-]+|\[((0|[1-9a-f][0-9a-f]{0,3}):){7}(0|[1-9a-f][0-9a-f]{0,3})\])(:[1-9][0-9]*)?$'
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

Before the window, run this second query on 1.0.0-rc.31 with the same database role.
It estimates how many results will lose their text.
A positive count does not stop the upgrade.
Check that the workspace owners accept the loss before you proceed.
Let reviews finish and run the query again after you stop all roles.
Compare the count with the number in the log of the migration Job.

```sql
WITH RECURSIVE sources AS (
 SELECT c.workspace_id,c.id,c.kind,c.state,c.config,c.config->>'serverUrl' AS server_url,
   CASE WHEN c.state='PENDING' THEN now() ELSE c.updated_at END AS updated_at,
   (c.config->>'gitlabGroupId')::bigint AS gitlab_group_id,
   coalesce((c.config->>'installationId')::bigint,
     CASE WHEN c.config->>'type'='GITHUB_APP' AND c.instance_key ~ '^[1-9][0-9]{0,17}$' THEN c.instance_key::bigint END) AS installation_id,
   p.id AS registered_id,
   CASE WHEN lower(rtrim(p.server_url,'/')) ~ '^[a-z][a-z0-9+.-]*://([a-z0-9.-]+|\[((0|[1-9a-f][0-9a-f]{0,3}):){7}(0|[1-9a-f][0-9a-f]{0,3})\])(:[1-9][0-9]*)?$' THEN p.id END AS provider_id
 FROM public.connection c JOIN public.workspace w ON w.id=c.workspace_id
 LEFT JOIN public.identity_provider p ON p.type=c.kind AND p.server_url=c.config->>'serverUrl'
 WHERE w.status<>'PURGED' AND c.kind IN ('GITHUB','GITLAB') AND (c.state<>'PENDING'
   OR EXISTS (SELECT FROM public.connection_audit WHERE connection_id=c.id)
   OR EXISTS (SELECT FROM public.connection_provider_repair WHERE connection_id=c.id)
   OR EXISTS (SELECT FROM public.sync_job WHERE connection_id=c.id))
), verified AS (
 SELECT s.workspace_id,s.id,o.id AS organization_id FROM sources s JOIN public.workspace w ON w.id=s.workspace_id
 LEFT JOIN public.organization o ON o.id=w.organization_id AND o.provider_id=s.provider_id
   AND btrim(o.login)<>'' AND w.account_type='ORG'
 LEFT JOIN public.github_installation_request g ON g.workspace_id=s.workspace_id
   AND g.installation_id=s.installation_id AND g.status='ADOPTED'
 LEFT JOIN public."user" u ON u.provider_id=s.provider_id AND u.native_id=g.account_id
   AND lower(u.login)=lower(w.account_login) AND w.account_type='USER' AND w.organization_id IS NULL
 WHERE (s.kind='GITLAB' AND o.native_id=s.gitlab_group_id)
    OR (s.kind='GITHUB' AND ((o.id IS NOT NULL AND ((s.installation_id IS NULL AND s.config->>'accountId'=o.native_id::text)
         OR (g.account_kind='ORGANIZATION' AND g.account_id=o.native_id)))
      OR (g.account_kind='USER' AND u.id IS NOT NULL AND btrim(w.account_login)<>'')))
), roots AS (
 SELECT i.workspace_id,i.id,i.source_id AS repository_id,r.provider_id,r.native_id,i.parent_id IS NOT NULL AS conflict
 FROM public.item i JOIN public.repository r ON r.id=i.source_id WHERE i.kind='scm.repository'
), monitors AS (
 SELECT m.workspace_id,m.id,m.native_id,lower(m.name_with_owner) AS path,s.id AS proof,s.provider_id
 FROM public.repository_to_monitor m LEFT JOIN sources s ON s.workspace_id=m.workspace_id
   AND s.state='ACTIVE' AND s.registered_id IS NOT NULL
), evidence AS (
 SELECT workspace_id,native_id,min(provider_id) AS provider_id FROM (
   SELECT workspace_id,native_id,provider_id,conflict FROM roots
   UNION ALL
   SELECT workspace_id,native_id,provider_id,false FROM monitors WHERE proof IS NOT NULL
 ) e GROUP BY workspace_id,native_id
 HAVING count(DISTINCT provider_id)=1 AND bool_and(provider_id IS NOT NULL AND NOT conflict)
), candidates AS (
 SELECT m.workspace_id,m.native_id,m.path,e.provider_id,min(s.id) AS owner,
   bool_or(m.proof=s.id OR v.id IS NOT NULL OR s.gitlab_group_id IS NOT NULL) AS confirmed
 FROM monitors m JOIN evidence e USING (workspace_id,native_id)
 JOIN sources s ON (s.workspace_id,s.provider_id)=(m.workspace_id,e.provider_id) AND (m.proof IS NULL OR m.proof=s.id)
 LEFT JOIN verified v ON (v.workspace_id,v.id)=(s.workspace_id,s.id)
 GROUP BY m.workspace_id,m.id,m.native_id,m.path,e.provider_id HAVING count(*)=1
), selected AS (
 SELECT * FROM (SELECT c.*,count(*) OVER (PARTITION BY workspace_id,owner,path) AS matches FROM candidates c) a
 WHERE confirmed AND matches=1 AND btrim(path)<>''
), latest AS (
 SELECT DISTINCT ON (workspace_id) workspace_id,kind,server_url FROM sources
 ORDER BY workspace_id,(state='ACTIVE') DESC,updated_at DESC,id DESC
), stops AS (
 SELECT DISTINCT s.workspace_id,s.registered_id AS provider_id,n.native_id::bigint AS native_id FROM sources s
 CROSS JOIN LATERAL jsonb_to_record(nullif(s.config->'projectExclusions','null')) AS x("nativeIds" jsonb,"stopReceipts" jsonb)
 CROSS JOIN LATERAL (
   SELECT jsonb_array_elements_text(x."nativeIds") AS native_id UNION SELECT jsonb_object_keys(x."stopReceipts")
 ) n
 WHERE s.kind='GITLAB' AND (s.state='ACTIVE' OR NOT EXISTS (
   SELECT FROM monitors m JOIN latest l ON l.workspace_id=m.workspace_id AND l.kind='GITLAB' AND l.server_url=s.server_url
   WHERE m.workspace_id=s.workspace_id AND m.native_id=n.native_id::bigint))
), stopped AS (
 SELECT t.workspace_id,t.provider_id,t.native_id,min(s.id) AS owner FROM stops t
 JOIN sources s ON (s.workspace_id,s.provider_id)=(t.workspace_id,t.provider_id) AND s.kind='GITLAB'
 LEFT JOIN verified v ON (v.workspace_id,v.id)=(s.workspace_id,s.id)
 LEFT JOIN public.repository r ON (r.provider_id,r.native_id,r.organization_id)=(t.provider_id,t.native_id,v.organization_id)
 GROUP BY t.workspace_id,t.provider_id,t.native_id HAVING count(*)=1 AND count(r.id)=1
), bound AS (
 SELECT r.workspace_id,r.id,r.repository_id,r.provider_id,r.repository_id AS source_id,'scm.repository'::text AS kind
 FROM roots r LEFT JOIN selected a USING (workspace_id,provider_id,native_id)
 LEFT JOIN stopped t USING (workspace_id,provider_id,native_id)
 WHERE NOT r.conflict AND num_nonnulls(a.owner,t.owner)=1
 UNION ALL
 SELECT i.workspace_id,i.id,b.repository_id,b.provider_id,i.source_id,i.kind::text
 FROM bound b JOIN public.item i ON (i.workspace_id,i.parent_id)=(b.workspace_id,b.id)
 LEFT JOIN public.issue w ON w.id=i.source_id AND w.repository_id=b.repository_id AND w.provider_id=b.provider_id
 LEFT JOIN public.pull_request_review v ON v.id=i.source_id AND v.pull_request_id=b.source_id AND v.provider_id=b.provider_id
 WHERE CASE i.kind
   WHEN 'scm.issue' THEN b.kind='scm.repository' AND w.issue_type='ISSUE'
   WHEN 'scm.pull_request' THEN b.kind='scm.repository' AND w.issue_type='PULL_REQUEST'
   WHEN 'scm.pull_request_review' THEN b.kind='scm.pull_request' AND v.id IS NOT NULL
   WHEN 'scm.file' THEN b.kind='scm.repository' AND i.path IS NOT NULL
   ELSE false END
), owned AS (
 SELECT workspace_id,id FROM bound
 UNION ALL
 SELECT i.workspace_id,i.id FROM public.item i
 JOIN public.outline_document d ON (d.workspace_id,d.id)=(i.workspace_id,i.source_id)
 JOIN public.connection c ON (c.workspace_id,c.id)=(d.workspace_id,d.connection_id) AND c.kind='OUTLINE'
 WHERE i.kind='docs.document' AND i.parent_id IS NULL
)
SELECT count(*) AS results_to_clear FROM public.result r
JOIN public.workspace w ON w.id=r.workspace_id AND w.status<>'PURGED'
JOIN public.item i ON (i.workspace_id,i.id)=(r.workspace_id,r.item_id)
JOIN public.review v ON (v.workspace_id,v.id)=(r.workspace_id,r.review_id) AND v.audience IS DISTINCT FROM 'TEAM'
JOIN public.item original ON (original.workspace_id,original.id)=(v.workspace_id,v.item_id)
WHERE (i.kind LIKE 'scm.%' OR i.kind='docs.document')
 AND original.kind NOT LIKE 'team.%' AND original.kind<>'design.board'
 AND NOT EXISTS (SELECT FROM owned b WHERE (b.workspace_id,b.id)=(i.workspace_id,i.id));
```

1. Record the selected repositories, exclusions and filters for each workspace.
2. Stop every role. Run the counts again. If any of the first four counts is positive, start the previous release and correct the problem.
3. Back up the database.
4. Verify that you can restore the backup.
5. Run both migrations in the same window. Keep all roles stopped until both migrations finish.
   The second migration updates the event and listener names in `event_publication`.
   A process from the previous release can write an old name after the migration updates the rows.
   The new release cannot deliver that event.
6. Compare the counts in the migration log with your records.
7. Start the new release.
8. After the next sync, check the selected repositories and filters.

The migration clears all repository reader lists and resets sync progress.
Work stays hidden until the provider confirms access again.

Some server classes move to new packages, so their logger names change.
A log level setting or a log search with an old package name no longer matches.
The class name at the end of a logger name stays the same.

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
The migration also deletes each invitation link that an active connection with a member list had blocked, because links now work beside such a connection.
The log of the migration Job shows how many links it deleted.

After the upgrade, a disconnect of the connection that supplies the members ends the memberships that only this connection gave.
In the previous release, these people stayed members.
Owners stay, and so does everyone who joins with an invitation link after the upgrade.
The migration keeps delivery receipts to prevent a webhook from running twice.

The migration applies each Slack message preference to the same user ID on each recorded Slack team of the workspace.
It includes disconnected teams and skips identities with a permanent erasure.
It covers only recorded teams.
Hephaestus no longer uses messages sent at or before the latest choice.
For a channel with no confirmed connection, remove the channel and erase its messages before you set it up again.

To go back, stop every role and restore the verified backup.
