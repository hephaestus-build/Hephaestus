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
END
$$;
