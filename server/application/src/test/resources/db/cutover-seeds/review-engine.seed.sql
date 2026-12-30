-- A practice with a workflow package of the earlier format, and three closed reviews. The first saved a result, the
-- second used it again, and the third names an account that is gone.
-- A release that has the change set gets the converted rows.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (978600, 'review-engine', 'Review engine', 'review-engine', 'ORG', 'SUSPENDED');
INSERT INTO account (id, display_name, status) VALUES (978601, 'Reviewed', 'ACTIVE'), (978602, 'Gone', 'DELETED');
INSERT INTO membership (workspace_id, account_id, role) VALUES (978600, 978601, 'MEMBER');
DO $$
DECLARE
    converted boolean := to_regclass('public.review_person') IS NOT NULL;
BEGIN
    INSERT INTO item (id, workspace_id, kind, source_id) VALUES (978603, 978600, 'scm.pull_request', 978603);
    INSERT INTO practice (id, workspace_id, slug, kind, current_version_id)
    VALUES (978604, 978600, 'explain-why', 'scm.pull_request', 978605);
    INSERT INTO practice_version (id, workspace_id, practice_id, number, definition)
    VALUES (978605, 978600, 978604, 1, (SELECT form FROM (VALUES ('{
        "name":"Explain why", "criteria":"Explain the purpose of the change.", "about":"AUTHOR",
        "reviewOn":{"state":{"state":["OPEN"]},"events":["scm.pull_request.opened"]},
        "reads":{"sources":[{"need":"REQUIRED","source":"scm.pull-request.core"}],"contract":"1.3.0"},
        "reviewedBy":{"by":"HEPHAESTUS","limits":[],"humanReason":null},
        "guidance":{"guide":null,"visual":null,"goingWell":null,"whyItMatters":null,"whatGoodLooksLike":null},
        "script":null, "scan":null, "lineNotes":false, "appliesWhen":null
    }'::jsonb)) AS practice(d),
        LATERAL (VALUES (d - 'scan' #- '{reads,contract}'), (d #- '{reads,contract}'), (d)) AS forms(form)
        WHERE public.practice_definition_complete(form) LIMIT 1));
    -- Let the insert trigger set the version's meaning key. Only then bypass immutability and result admission.
    SET LOCAL session_replication_role = replica;
    IF to_regclass('public.workflow_version') IS NOT NULL AND NOT converted THEN
        INSERT INTO workflow_version (id, workspace_id, workflow_key, version, digest, files, created_at)
        VALUES (978606, 978600, 'explain-why', 1, repeat('a', 64),
                '{"workflow.json": "{}", "workflow.ts": "export default null;"}', now());
        UPDATE practice_version SET workflow_version_id = 978606, workflow_practice_key = 'explain-why' WHERE id = 978605;
    END IF;
    INSERT INTO review
    SELECT written.* FROM generate_series(1, 3) n, jsonb_populate_record(NULL::review, jsonb_build_object(
        'id', '00000000-0000-4000-8000-00000097861' || n, 'workspace_id', 978600, 'item_id', 978603,
        'item_kind', 'scm.pull_request', 'item_version', 'v1', 'kind', 'ITEM', 'origin', 'REQUEST',
        'status', 'COMPLETE', 'ordered_at', now(), 'created_at', now(), 'completed_at', now(), 'rollout_revision', 0,
        'checks', '{}'::jsonb, 'cancel_requested', false, 'version_kind', 'ITEM_REVISION', 'audience', 'PERSONAL')) written;
    INSERT INTO result
    SELECT written.* FROM jsonb_populate_record(NULL::result, jsonb_build_object(
        'id', '00000000-0000-4000-8000-000000978621', 'workspace_id', 978600,
        'review_id', '00000000-0000-4000-8000-000000978611', 'practice_id', 978604, 'practice_version_id', 978605,
        'item_id', 978603, 'item_kind', 'scm.pull_request', 'item_version', 'v1', 'revision', 'v1',
        'person_account_id', 978601, 'about_account_id', 978601, 'about_role', 'AUTHOR', 'outcome', 'MET', 'coverage', '{}'::jsonb, 'evidence_version', 0, 'recorded_at', now())) written;
    INSERT INTO review_practice
    SELECT written.* FROM generate_series(1, 3) n, jsonb_populate_record(NULL::review_practice, jsonb_build_object(
        'review_id', '00000000-0000-4000-8000-00000097861' || n, 'workspace_id', 978600, 'practice_id', 978604,
        'practice_version_id', 978605, 'level', 'ITEM', 'about', 'AUTHOR',
        'status', CASE WHEN n = 1 OR (n = 2 AND NOT converted) THEN 'DONE' ELSE 'WITHHELD' END,
        'reason', CASE WHEN n = 3 THEN 'CANCELLED' WHEN n = 2 AND converted THEN 'EARLIER_RESULT' END)) written;
    INSERT INTO review_item
    SELECT written.* FROM generate_series(1, 3) n, jsonb_populate_record(NULL::review_item, jsonb_build_object(
        'review_id', '00000000-0000-4000-8000-00000097861' || n, 'workspace_id', 978600, 'practice_id', 978604,
        'item_id', 978603, 'item_kind', 'scm.pull_request', 'item_version', 'v1', 'attempted_at', now(),
        'state', CASE WHEN n = 1 THEN 'JUDGED' WHEN n = 2 AND NOT converted THEN 'REUSED' ELSE 'WITHHELD' END,
        'reason', CASE WHEN n = 3 THEN 'CANCELLED' WHEN n = 2 AND converted THEN 'EARLIER_RESULT' END,
        'result_id', CASE WHEN n < 3 THEN '00000000-0000-4000-8000-000000978621' END,
        'detail', CASE WHEN converted THEN '{}'::jsonb
                       ELSE jsonb_build_object('developerId', CASE WHEN n < 3 THEN 978601 ELSE 978602 END) END)) written;
    IF converted THEN
        INSERT INTO review_person (workspace_id, review_id, account_id, role)
        SELECT 978600, ('00000000-0000-4000-8000-00000097861' || n)::uuid, 978601, 'AUTHOR' FROM generate_series(1, 2) n;
    END IF;
END
$$;
