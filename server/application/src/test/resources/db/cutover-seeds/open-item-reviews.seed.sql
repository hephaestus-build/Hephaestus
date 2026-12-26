-- A release that already ran the conversion has ended the queued review and trial.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (978510, 'open-item-reviews', 'Item reviews', 'open-item-reviews', 'ORG', 'SUSPENDED');
INSERT INTO item (id, workspace_id, kind, source_id)
VALUES (978511, 978510, 'scm.pull_request', 978511);
INSERT INTO practice (id, workspace_id, slug, kind, current_version_id)
VALUES (978512, 978510, 'explain-why', 'scm.pull_request', 978513);
INSERT INTO practice_version (id, workspace_id, practice_id, number, definition)
VALUES (978513, 978510, 978512, 1, '{
    "name":"Explain why", "criteria":"Explain the purpose of the change.", "about":"AUTHOR",
    "reviewOn":{"state":{"state":["OPEN"]},"events":["scm.pull_request.opened"]},
    "reads":{"sources":[{"need":"REQUIRED","source":"scm.pull-request.core"}],"contract":"1.3.0"},
    "reviewedBy":{"by":"HEPHAESTUS","limits":[],"humanReason":null},
    "guidance":{"guide":null,"visual":null,"goingWell":null,"whyItMatters":null,"whatGoodLooksLike":null},
    "script":null, "scan":null, "lineNotes":false, "appliesWhen":null
}');
DO $$
DECLARE
    converted boolean := EXISTS (SELECT FROM databasechangelog WHERE id = '1798273079099-1');
    queued uuid := '00000000-0000-4000-8000-000000978514';
BEGIN
    INSERT INTO review (id, workspace_id, item_id, item_version, kind, origin, ordered_at, version_kind, audience,
                        status, stop_reason, completed_at)
    VALUES (queued, 978510, 978511, 'v1', 'ITEM', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL',
            CASE WHEN converted THEN 'CANCELLED' ELSE 'QUEUED' END, CASE WHEN converted THEN 'CANCELLED' END,
            CASE WHEN converted THEN now() END),
           ('00000000-0000-4000-8000-000000978515', 978510, 978511, 'v1', 'ITEM', 'REQUEST', now(),
            'ITEM_REVISION', 'PERSONAL', 'COMPLETE', NULL, now()),
           ('00000000-0000-4000-8000-000000978516', 978510, 978511, 'v1',
            CASE WHEN EXISTS (SELECT FROM databasechangelog WHERE id = '1798241034458-1')
                 THEN 'TRIAL' ELSE 'ITEM' END,
            'TRIAL', now(), 'ITEM_REVISION', 'OPERATIONAL',
            CASE WHEN converted THEN 'CANCELLED' ELSE 'QUEUED' END, CASE WHEN converted THEN 'CANCELLED' END,
            CASE WHEN converted THEN now() END);
    INSERT INTO review_practice (review_id, workspace_id, practice_id, practice_version_id, level, status, reason)
    VALUES (queued, 978510, 978512, 978513, 'ITEM', CASE WHEN converted THEN 'WITHHELD' ELSE 'QUEUED' END,
            CASE WHEN converted THEN 'CANCELLED' END);
    INSERT INTO review_item (review_id, workspace_id, practice_id, item_id, item_version, state, reason, attempted_at, detail)
    VALUES (queued, 978510, 978512, 978511, 'v1', CASE WHEN converted THEN 'WITHHELD' ELSE 'LISTED' END,
            CASE WHEN converted THEN 'CANCELLED' END, CASE WHEN converted THEN now() END,
            CASE WHEN converted THEN '{"developerId":42,"withholdingMessage":"The review ended before this practice was measured."}'::jsonb
                 ELSE '{"developerId":42}'::jsonb END);
END
$$;
