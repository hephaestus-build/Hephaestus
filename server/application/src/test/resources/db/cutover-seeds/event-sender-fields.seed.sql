-- Keep the rows out of the claim window until the upgrade check.
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status)
VALUES (974801, 'event-sender-974801', 'Stored events', 'event-sender-974801', 'ORG', 'ACTIVE');

INSERT INTO provider_event (id, workspace_id, provider, subject, scope_key, delivery_key, payload, state,
                            attempt, failures, lease_epoch, available_at, ended_at, error_class)
SELECT id, 974801, provider, subject, '974801:' || regexp_replace(subject, '[.][^.]*$', ''), 'sender-' || id,
       convert_to(body, 'UTF8'), state, 1, 0, 1, now() + interval '1 year',
       CASE WHEN state = 'DEAD' THEN now() END, CASE WHEN state = 'DEAD' THEN 'failure' END
FROM (VALUES
    (974801, 'slack', 'slack.T1.D9.message_im', 'DEAD', '{"event":{"ts":"100.1"}}'),
    (974802, 'github', 'github.owner.repo.issues', 'QUEUED', '{"issue":{"id":1},"repository":{"id":2}}'),
    (974803, 'outline', 'outline.sub.documents~update', 'QUEUED', '{}'),
    (974804, 'gitlab', 'gitlab.?connection.7.issue', 'QUEUED', '{}'),
    (974805, 'outline', 'outline.sub.documents~delete', 'QUEUED', '{}')
) AS event(id, provider, subject, state, body);

DO $$
BEGIN
    IF EXISTS (SELECT FROM information_schema.columns WHERE table_schema = 'public'
               AND table_name = 'provider_event' AND column_name = 'headers') THEN
        UPDATE provider_event SET headers = CASE id
            WHEN 974801 THEN '{"Hephaestus-Source-Server-Url":"https://slack.com","Hephaestus-Producer":"MENTOR",
                "Hephaestus-Slack-Source":"D9/100.1","Hephaestus-Slack-Source-Author":"U1","traceparent":"parent"}'::jsonb
            WHEN 974802 THEN '{"Hephaestus-GitHub-Installation-Id":"7","Hephaestus-GitHub-Items":"issue:1,repository:2"}'::jsonb
            WHEN 974803 THEN '{"Hephaestus-Route":"key/route","Hephaestus-Outline-Document":"d","Hephaestus-Outline-Collection":"c"}'::jsonb
            WHEN 974804 THEN '{"Hephaestus-Route-Workspace":"974801","Hephaestus-Route-Origin":"https://gitlab.com",
                "Hephaestus-Route-Group-Id":"42","Hephaestus-Route-Group-Path":"g"}'::jsonb
            ELSE '{}'::jsonb END
        WHERE id BETWEEN 974801 AND 974805;
    ELSE
        UPDATE provider_event SET source_server_url = 'https://slack.com', producer = 'MENTOR', author = 'U1',
            about = ARRAY['message:D9/100.1'], trace_context = '{"traceparent":"parent"}' WHERE id = 974801;
        UPDATE provider_event SET about = ARRAY['issue:1','repository:2'] WHERE id = 974802;
        UPDATE provider_event SET sender = '{"type":"SUBSCRIPTION","route":"key/route"}',
            about = ARRAY['document:d','collection:c'] WHERE id = 974803;
    END IF;
END $$;
