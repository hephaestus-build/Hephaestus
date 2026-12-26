DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM provider_event WHERE id = 974801 AND state = 'DEAD'
        AND source_server_url = 'https://slack.com' AND producer = 'MENTOR' AND author = 'U1'
        AND about = ARRAY['message:D9/100.1'] AND trace_context = '{"traceparent":"parent"}'
        AND convert_from(payload, 'UTF8') = '{"event":{"ts":"100.1"}}')
    OR NOT EXISTS (SELECT FROM provider_event WHERE id = 974802 AND source_server_url IS NULL
        AND about @> ARRAY['issue:1','repository:2'] AND cardinality(about) = 2)
    OR NOT EXISTS (SELECT FROM provider_event WHERE id = 974803
        AND sender = '{"type":"SUBSCRIPTION","route":"key/route"}' AND about = ARRAY['document:d','collection:c'])
    OR NOT EXISTS (SELECT FROM provider_event WHERE id = 974804 AND sender IS NULL AND about = '{}')
    OR NOT EXISTS (SELECT FROM provider_event WHERE id = 974805 AND about = '{}')
    THEN RAISE EXCEPTION 'A stored event lost its sender, resources or content'; END IF;
END $$;
