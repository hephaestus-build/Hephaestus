DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM review_job WHERE workspace_id = 987401 AND id = '00000000-0000-4000-8000-000000987403'
        AND capture = '{"attempt":0,"sourceSummary":{"contractVersion":"3.3.0",
            "catalogDigest":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
            "itemKind":"test.item","capturedAt":"2026-08-03T00:00:00Z",
            "sources":[{"kind":"test.source","state":{"availability":"UNAVAILABLE","reasonCode":"NOT_FOUND"}}]}}'::jsonb)
    THEN
        RAISE EXCEPTION 'The review job lost its capture facts or kept its inventory';
    END IF;
    IF NOT EXISTS (SELECT FROM review_job WHERE workspace_id = 987401 AND id = '00000000-0000-4000-8000-000000987405'
        AND capture->'manifest' IS NULL AND capture #> '{sourceSummary,sources}' = '[]'::jsonb)
    THEN
        RAISE EXCEPTION 'The empty list of sources was not preserved';
    END IF;
    -- An upgrade from before the review call journal cancels open reviews before this change runs.
    IF NOT EXISTS (SELECT FROM review_job WHERE workspace_id = 987401 AND id = '00000000-0000-4000-8000-000000987408'
        AND ((status = 'CANCELLED' AND cancellation_reason = 'CONTRACT_CHANGED' AND capture->'manifest' IS NULL)
            OR (status = 'RUNNING' AND capture = '{"attempt":0,"runId":"00000000-0000-4000-8000-000000987407",
                "manifest":{"sources":[],"citableTexts":[{"path":"missing"}]}}'::jsonb)))
    THEN
        RAISE EXCEPTION 'An open job lost its capture despite the missing index';
    END IF;
    IF NOT EXISTS (SELECT FROM review_job WHERE workspace_id = 987401 AND id = '00000000-0000-4000-8000-000000987421'
        AND capture = '{"attempt":0}'::jsonb)
        OR NOT EXISTS (SELECT FROM review_job WHERE workspace_id = 987401 AND id = '00000000-0000-4000-8000-000000987422'
        AND capture->'manifest' IS NULL AND capture #> '{sourceSummary,sources}' = '[]'::jsonb)
    THEN
        RAISE EXCEPTION 'A null index or a missing list of sources was not handled';
    END IF;
END
$$;
