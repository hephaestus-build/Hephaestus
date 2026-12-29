-- Use the listener and event names of the release that wrote the publication.
DO $$
DECLARE
    root text := 'de.tum.cit.aet.hephaestus.';
    listener text := CASE
        WHEN EXISTS (SELECT FROM databasechangelog WHERE id = '1797757201000-1') THEN 'mentor.slack.item.SlackThreadEventScheduler'
        ELSE 'integration.slack.item.SlackThreadEventScheduler' END;
    event_name text := root || CASE
        WHEN EXISTS (SELECT FROM databasechangelog WHERE id = '1797757201000-1') THEN 'reviews.spi.ReviewCompleted'
        WHEN EXISTS (SELECT FROM databasechangelog WHERE id = '1797584401000-1') THEN 'reviews.practices.spi.ReviewCompleted'
        ELSE 'practices.spi.ReviewCompleted' END;
BEGIN
    INSERT INTO event_publication (id, listener_id, event_type, serialized_event, publication_date, completion_date, status, completion_attempts)
    -- A completed delivery keeps the historical listener even on a release that already ran the migration.
    SELECT id, root || CASE WHEN completed IS NULL AND EXISTS (SELECT FROM databasechangelog WHERE id = '1798508493089-1')
                           THEN 'reviews.review.ReviewedItemListener' ELSE listener END
                    || '.onReviewCompleted(' || event_name || ')', event_name,
           '{"reviewId":"0c6e8f62-07b9-4bf3-b4eb-c409d81aa035","workspaceId":7}', now(), completed, state, 2
    FROM (VALUES ('2d4d62a0-2531-4124-b8a0-ccec54c39aa2'::uuid, NULL, 'FAILED'),
                 ('22ec8c67-0c10-4be7-93fa-a1d379d19e0b'::uuid, now(), 'COMPLETED')) AS deliveries(id, completed, state);
END $$;
