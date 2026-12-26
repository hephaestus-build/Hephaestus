-- TEST ONLY. Execute only in the isolated team-proof drill release's database, after the capacity bench seed.
-- The #5411 proof's two workspaces (learning-fund/TEAM-PROOF.md § Cast and fixtures). lf-proof has the team mentor on,
-- so its team work may reach a model; lf-refused has it off. The update also runs when a rerun inserts nothing.
-- Creating a workspace over the API needs a GitHub or GitLab integration, which a team board workspace has none of.
-- The cast, the practice and the teams are seeded over the API.
BEGIN;
DO $$ BEGIN
    IF EXISTS (SELECT FROM workspace WHERE id NOT IN (986600, 987100, 987101))
        OR EXISTS (SELECT FROM account WHERE display_name !~ '^capacity-bench-[0-9]{3}$') THEN
        RAISE EXCEPTION 'Refusing a database with non-synthetic workspaces or accounts';
    END IF;
END $$;
INSERT INTO workspace (id, account_login, account_type, display_name, slug, status, public_activity_enabled)
VALUES (987100, 'lf-proof', 'ORG', 'Synthetic team proof', 'lf-proof', 'ACTIVE', false),
       (987101, 'lf-refused', 'ORG', 'Synthetic refused team proof', 'lf-refused', 'ACTIVE', false)
ON CONFLICT DO NOTHING;
INSERT INTO practice_settings (workspace_id, version) VALUES (987100, 0), (987101, 0) ON CONFLICT DO NOTHING;
INSERT INTO review_settings (workspace_id, version) VALUES (987100, 0), (987101, 0) ON CONFLICT DO NOTHING;
INSERT INTO feedback_settings (workspace_id, version, delivery_status)
VALUES (987100, 0, 'PAUSED'), (987101, 0, 'PAUSED')
ON CONFLICT DO NOTHING;
UPDATE workspace SET team_mentor_enabled = (id = 987100) WHERE id IN (987100, 987101);
INSERT INTO membership (workspace_id, account_id, role, role_source, hidden, review_selected, onboarding_seen_revision, public_activity_seen, joined_at)
SELECT w.id, a.id, 'OWNER', 'PERSON', false, false, 0, false, now()
FROM workspace w CROSS JOIN account a
WHERE w.id IN (987100, 987101) AND a.display_name IN ('capacity-bench-000', 'capacity-bench-001')
ON CONFLICT DO NOTHING;
-- A and B of the cast: current members of lf-proof.
INSERT INTO membership (workspace_id, account_id, role, role_source, hidden, review_selected, onboarding_seen_revision, public_activity_seen, joined_at)
SELECT 987100, a.id, 'MEMBER', 'PERSON', false, false, 0, false, now()
FROM account a
WHERE a.display_name IN ('capacity-bench-002', 'capacity-bench-003')
ON CONFLICT DO NOTHING;
-- The capacity bench seed links an identity only to the accounts that signed in before it ran, the admin alone.
-- The staff, A and B sign in later, and an account without an identity cannot store a conversation entry
-- (the person-data write fence holds an account write on its identities), so they get the same synthetic link.
INSERT INTO "user" (created_at, updated_at, native_id, provider_id, login, name, type, avatar_url, html_url)
SELECT now(), now(), a.id, p.id, a.display_name, a.display_name, 'USER', '', 'http://127.0.0.1:18080/synthetic'
FROM account a JOIN identity_provider p ON p.type = 'GITLAB' AND p.server_url = 'http://127.0.0.1:18080'
WHERE a.display_name IN ('capacity-bench-001', 'capacity-bench-002', 'capacity-bench-003')
ON CONFLICT DO NOTHING;
INSERT INTO identity (account_id, provider_id, provider_user_key, provider_team_id, linked_via, linked_at, last_login_at)
SELECT a.id, p.id, a.id::text, '', 'SIGN_IN', now(), now()
FROM account a JOIN identity_provider p ON p.type = 'GITLAB' AND p.server_url = 'http://127.0.0.1:18080'
WHERE a.display_name IN ('capacity-bench-001', 'capacity-bench-002', 'capacity-bench-003')
ON CONFLICT DO NOTHING;
DO $$ BEGIN
    IF (SELECT count(*) FROM membership m JOIN account a ON a.id = m.account_id
        WHERE m.workspace_id = 987100 AND m.role = 'MEMBER' AND a.status = 'ACTIVE'
          AND a.display_name IN ('capacity-bench-002', 'capacity-bench-003')) <> 2 THEN
        RAISE EXCEPTION 'A and B must be active members of lf-proof';
    END IF;
    IF (SELECT count(DISTINCT a.id) FROM account a JOIN identity i ON i.account_id = a.id
        WHERE a.display_name IN ('capacity-bench-001', 'capacity-bench-002', 'capacity-bench-003')) <> 3 THEN
        RAISE EXCEPTION 'The staff, A and B must each have a sign-in identity';
    END IF;
    IF (SELECT count(*) FROM workspace WHERE id IN (987100, 987101) AND status = 'ACTIVE') <> 2 THEN
        RAISE EXCEPTION 'Proof workspaces missing';
    END IF;
    IF (SELECT count(*) FROM membership m JOIN account a ON a.id = m.account_id
        WHERE m.workspace_id IN (987100, 987101) AND m.role = 'OWNER' AND a.display_name = 'capacity-bench-001'
          AND a.app_role <> 'APP_ADMIN') <> 2 THEN
        RAISE EXCEPTION 'The proof staff must own both workspaces without instance administration';
    END IF;
    IF EXISTS (SELECT FROM workspace WHERE team_mentor_enabled AND id <> 987100)
        OR NOT (SELECT team_mentor_enabled FROM workspace WHERE id = 987100) THEN
        RAISE EXCEPTION 'Only lf-proof may have the team mentor on';
    END IF;
END $$;
SELECT json_build_object('proof_workspaces', count(*)) FROM workspace WHERE id IN (987100, 987101);
COMMIT;
