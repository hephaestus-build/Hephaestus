-- MCP client grants of the previous release. The client name is the status that the upgrade must give: an open grant that
-- reads practices ends. An open grant for plans alone or for publication alone stays, and a grant that ended before keeps
-- the time of its end, which is here the time of its creation. A release that has the change set ended the first three
-- itself.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (986101, 'mcp-grants', 'MCP grants', 'mcp-grants', 'ORG', 'SUSPENDED');
INSERT INTO account (id, display_name) VALUES (986101, 'MCP admin');
INSERT INTO mcp_client_grant (id, workspace_id, account_id, client_id, client_name, redirect_uri, resource, scopes,
                              code_challenge, status, expires_at, approved_at, ended_at, created_at)
SELECT ('00000000-0000-4000-8000-00000098610' || n)::uuid, 986101, 986101, 'https://client.example/c.json', after,
       'http://127.0.0.1/callback', 'https://hephaestus.example/api/workspaces/mcp-grants/mcp', scopes, 'challenge',
       CASE WHEN release.converted THEN after ELSE before END, now() + interval '30 days', now(),
       CASE WHEN before IN ('REVOKED', 'EXPIRED', 'REFUSED') THEN now() - interval '1 day'
            WHEN release.converted AND after = 'REVOKED' THEN now() END,
       now() - interval '1 day'
FROM (VALUES (1, 'practices:read', 'ACTIVE', 'REVOKED'),
             (2, 'plans:read practices:write', 'APPROVED', 'REVOKED'),
             (3, 'practices:read practices:publish', 'PENDING', 'REVOKED'),
             (4, 'plans:read plans:draft', 'PENDING', 'PENDING'),
             (5, 'practices:publish', 'PENDING', 'PENDING'),
             (6, 'practices:read', 'REVOKED', 'REVOKED'),
             (7, 'practices:read', 'EXPIRED', 'EXPIRED'),
             (8, 'practices:read', 'REFUSED', 'REFUSED')) AS grants(n, scopes, before, after),
     (SELECT EXISTS (SELECT FROM information_schema.columns
                     WHERE table_schema = 'public' AND table_name = 'feedback_response'
                       AND column_name = 'admins_may_read') AS converted) AS release;
