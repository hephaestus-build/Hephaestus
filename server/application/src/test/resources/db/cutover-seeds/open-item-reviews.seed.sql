-- A release that already ran the conversion has ended the queued review and trial.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (978510, 'open-item-reviews', 'Item reviews', 'open-item-reviews', 'ORG', 'SUSPENDED');
INSERT INTO item (id, workspace_id, kind, source_id)
VALUES (978511, 978510, 'scm.pull_request', 978511);
INSERT INTO practice (id, workspace_id, slug, kind, current_version_id)
VALUES (978512, 978510, 'explain-why', 'scm.pull_request', 978513);
INSERT INTO practice_version (id, workspace_id, practice_id, number, definition)
VALUES (978513, 978510, 978512, 1, (SELECT CASE
        WHEN EXISTS (SELECT FROM databasechangelog WHERE id = '1798604671463-8') THEN (d #- '{reads,contract}') - 'scan'
        WHEN EXISTS (SELECT FROM databasechangelog WHERE id = '1798502432000-1') THEN d #- '{reads,contract}'
        ELSE d END FROM (VALUES ('{
    "name":"Explain why", "criteria":"Explain the purpose of the change.", "about":"AUTHOR",
    "reviewOn":{"state":{"state":["OPEN"]},"events":["scm.pull_request.opened"]},
    "reads":{"sources":[{"need":"REQUIRED","source":"scm.pull-request.core"}],"contract":"1.3.0"},
    "reviewedBy":{"by":"HEPHAESTUS","limits":[],"humanReason":null},
    "guidance":{"guide":null,"visual":null,"goingWell":null,"whyItMatters":null,"whatGoodLooksLike":null},
    "script":null, "scan":null, "lineNotes":false, "appliesWhen":null
}'::jsonb)) AS practice(d)));
DO $$
DECLARE
    converted boolean := EXISTS (SELECT FROM databasechangelog WHERE id = '1798273079099-1');
    records_item_kind boolean := EXISTS (
        SELECT FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'review' AND column_name = 'item_kind');
    queued uuid := '00000000-0000-4000-8000-000000978514';
    seeded record;
    status text;
    detail jsonb;
BEGIN
    FOR seeded IN
        SELECT * FROM (VALUES
            (queued, 'ITEM', 'REQUEST', 'PERSONAL', false),
            ('00000000-0000-4000-8000-000000978515', 'ITEM', 'REQUEST', 'PERSONAL', true),
            ('00000000-0000-4000-8000-000000978516',
             CASE WHEN EXISTS (SELECT FROM databasechangelog WHERE id = '1798241034458-1')
                  THEN 'TRIAL' ELSE 'ITEM' END, 'TRIAL', 'OPERATIONAL', false)
        ) AS reviews(id, kind, origin, audience, complete)
    LOOP
        status := CASE WHEN seeded.complete THEN 'COMPLETE' WHEN converted THEN 'CANCELLED' ELSE 'QUEUED' END;
        IF records_item_kind THEN
            INSERT INTO review (id, workspace_id, item_id, item_kind, item_version, kind, origin, ordered_at,
                                version_kind, audience, status, stop_reason, completed_at)
            VALUES (seeded.id, 978510, 978511, 'scm.pull_request', 'v1', seeded.kind, seeded.origin, now(),
                    'ITEM_REVISION', seeded.audience, status, CASE WHEN status = 'CANCELLED' THEN status END,
                    CASE WHEN status <> 'QUEUED' THEN now() END);
        ELSE
            INSERT INTO review (id, workspace_id, item_id, item_version, kind, origin, ordered_at,
                                version_kind, audience, status, stop_reason, completed_at)
            VALUES (seeded.id, 978510, 978511, 'v1', seeded.kind, seeded.origin, now(),
                    'ITEM_REVISION', seeded.audience, status, CASE WHEN status = 'CANCELLED' THEN status END,
                    CASE WHEN status <> 'QUEUED' THEN now() END);
        END IF;
    END LOOP;
    -- A release without the column level ignores that key.
    INSERT INTO review_practice
    SELECT (jsonb_populate_record(NULL::review_practice, jsonb_build_object(
        'review_id', queued, 'workspace_id', 978510, 'practice_id', 978512, 'practice_version_id', 978513,
        'level', 'ITEM', 'status', CASE WHEN converted THEN 'WITHHELD' ELSE 'QUEUED' END,
        'reason', CASE WHEN converted THEN 'CANCELLED' END))).*;
    detail := CASE WHEN converted THEN '{"developerId":42,"withholdingMessage":"The review ended before this practice was measured."}'::jsonb
                   ELSE '{"developerId":42}'::jsonb END;
    IF records_item_kind THEN
        INSERT INTO review_item (review_id, workspace_id, practice_id, item_id, item_kind, item_version, state, reason, attempted_at, detail)
        VALUES (queued, 978510, 978512, 978511, 'scm.pull_request', 'v1', CASE WHEN converted THEN 'WITHHELD' ELSE 'LISTED' END,
                CASE WHEN converted THEN 'CANCELLED' END, CASE WHEN converted THEN now() END, detail);
    ELSE
        INSERT INTO review_item (review_id, workspace_id, practice_id, item_id, item_version, state, reason, attempted_at, detail)
        VALUES (queued, 978510, 978512, 978511, 'v1', CASE WHEN converted THEN 'WITHHELD' ELSE 'LISTED' END,
                CASE WHEN converted THEN 'CANCELLED' END, CASE WHEN converted THEN now() END, detail);
    END IF;
END
$$;
