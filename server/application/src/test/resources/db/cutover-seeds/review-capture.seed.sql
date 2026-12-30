-- An ended job in a suspended workspace. A release that has already converted its captures writes the summary.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (987401, 'review-capture', 'Review capture', 'review-capture', 'ORG', 'SUSPENDED');
INSERT INTO item (id, workspace_id, kind, source_id) VALUES (987401, 987401, 'test.item', 987401);
DO $$
DECLARE
    summary jsonb := '{"contractVersion":"3.3.0","catalogDigest":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
        "itemKind":"test.item","capturedAt":"2026-08-03T00:00:00Z",
        "sources":[{"kind":"test.source","state":{"availability":"UNAVAILABLE","reasonCode":"NOT_FOUND"}}]}';
    saved jsonb;
BEGIN
    IF EXISTS (SELECT FROM information_schema.columns
               WHERE table_schema = 'public' AND table_name = 'review' AND column_name = 'item_kind') THEN
        INSERT INTO review (id, workspace_id, item_id, kind, item_version, origin, status, stop_reason, ordered_at,
                            completed_at, version_kind, audience, item_kind)
        VALUES ('00000000-0000-4000-8000-000000987401', 987401, 987401, 'ITEM', 'test:1', 'REQUEST', 'FAILED',
                'EXECUTION_FAILED', now(), now(), 'ITEM_REVISION', 'PERSONAL', 'test.item');
    ELSE
        INSERT INTO review (id, workspace_id, item_id, kind, item_version, origin, status, stop_reason, ordered_at,
                            completed_at, version_kind, audience)
        VALUES ('00000000-0000-4000-8000-000000987401', 987401, 987401, 'ITEM', 'test:1', 'REQUEST', 'FAILED',
                'EXECUTION_FAILED', now(), now(), 'ITEM_REVISION', 'PERSONAL');
    END IF;
    INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, state, lease_epoch, stop_reason, started_at, ended_at)
    VALUES ('00000000-0000-4000-8000-000000987402', 987401, 'REVIEW', 'BATCH', 'review-capture', 'ENDED', 1, 'FAILED', now(), now());
    IF EXISTS (SELECT FROM databasechangelog WHERE filename LIKE '%-fix-review-capture-row.xml') THEN
        saved := jsonb_build_object('sourceSummary', summary);
    ELSE
        saved := jsonb_build_object('manifest', jsonb_set(summary, '{sources,0,files}', '[]')
            || '{"files":[],"refusals":[],"citableTexts":[{"path":"private"}]}'::jsonb);
    END IF;
    INSERT INTO review_job (id, review_id, workspace_id, run_id, submitted_at, status, processing_status, completed_at,
                            trace_id, input, config_snapshot, capture)
    VALUES ('00000000-0000-4000-8000-000000987403', '00000000-0000-4000-8000-000000987401', 987401,
            '00000000-0000-4000-8000-000000987402', now(), 'FAILED', 'DONE', now(),
            lpad('987401', 32, '0'), '{}', '{}', saved || '{"attempt":0}'::jsonb);
    -- An ended job with no sources still has a list, even when it is empty.
    INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, state, lease_epoch, stop_reason, started_at, ended_at)
    VALUES ('00000000-0000-4000-8000-000000987404', 987401, 'REVIEW', 'BATCH', 'review-capture-empty', 'ENDED', 1, 'FAILED', now(), now());
    INSERT INTO review_job (id, review_id, workspace_id, run_id, submitted_at, status, processing_status, completed_at,
                            trace_id, input, config_snapshot, capture)
    VALUES ('00000000-0000-4000-8000-000000987405', '00000000-0000-4000-8000-000000987401', 987401,
            '00000000-0000-4000-8000-000000987404', now(), 'FAILED', 'DONE', now(),
            lpad('987405', 32, '0'), '{}', '{}', CASE WHEN saved->'manifest' IS NOT NULL
                THEN jsonb_set(saved, '{manifest,sources}', '[]')
                ELSE jsonb_set(saved, '{sourceSummary,sources}', '[]') END);

    -- An absent list of sources and a JSON null are different from a valid capture.
    INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, state, lease_epoch, stop_reason, started_at, ended_at)
    SELECT ('00000000-0000-4000-8000-00000098741' || n)::uuid, 987401, 'REVIEW', 'BATCH', 'review-capture-null-' || n,
           'ENDED', 1, 'FAILED', now(), now() FROM generate_series(1, 2) n;
    INSERT INTO review_job (id, review_id, workspace_id, run_id, submitted_at, status, processing_status, completed_at,
                            trace_id, input, config_snapshot, capture)
    SELECT ('00000000-0000-4000-8000-00000098742' || n)::uuid, '00000000-0000-4000-8000-000000987401', 987401,
           ('00000000-0000-4000-8000-00000098741' || n)::uuid, now(), 'FAILED', 'DONE', now(),
           lpad('98742' || n, 32, '0'), '{}', '{}',
           CASE WHEN saved->'manifest' IS NULL THEN
                    CASE WHEN n = 1 THEN '{"attempt":0}'::jsonb ELSE jsonb_set(saved, '{sourceSummary,sources}', '[]') END
                WHEN n = 1 THEN '{"manifest":null,"attempt":0}'::jsonb
                ELSE jsonb_build_object('manifest', summary - 'sources') END
    FROM generate_series(1, 2) n;

    -- A running attempt whose recorded index is missing. Keep its original capture for diagnosis.
    INSERT INTO item (id, workspace_id, kind, source_id) VALUES (987406, 987401, 'test.item', 987406);
    IF EXISTS (SELECT FROM information_schema.columns
               WHERE table_schema = 'public' AND table_name = 'review' AND column_name = 'item_kind') THEN
        INSERT INTO review (id, workspace_id, item_id, kind, item_version, origin, ordered_at, version_kind, audience, item_kind)
        VALUES ('00000000-0000-4000-8000-000000987406', 987401, 987406, 'ITEM', 'test:1', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL', 'test.item');
    ELSE
        INSERT INTO review (id, workspace_id, item_id, kind, item_version, origin, ordered_at, version_kind, audience)
        VALUES ('00000000-0000-4000-8000-000000987406', 987401, 987406, 'ITEM', 'test:1', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL');
    END IF;
    INSERT INTO agent_run (id, workspace_id, kind, band, concurrency_key, state, lease_epoch, leased_until, started_at)
    VALUES ('00000000-0000-4000-8000-000000987407', 987401, 'REVIEW', 'BATCH', 'review-capture-open', 'LEASED', 1,
            now() + interval '30 days', now());
    INSERT INTO review_job (id, review_id, workspace_id, run_id, submitted_at, status, processing_status, started_at,
                            trace_id, input, config_snapshot, capture)
    VALUES ('00000000-0000-4000-8000-000000987408', '00000000-0000-4000-8000-000000987406', 987401,
            '00000000-0000-4000-8000-000000987407', now(), 'RUNNING', 'NONE', now(),
            lpad('987408', 32, '0'), '{}', '{}', '{"attempt":0,"runId":"00000000-0000-4000-8000-000000987407",
                "manifest":{"sources":[],"citableTexts":[{"path":"missing"}]}}');
END
$$;
