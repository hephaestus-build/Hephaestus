#### 🔴 Stop every role before the upgrade converts stored webhook events

- **When:** before the window, in the window
- **Action:** Follow the [stopped upgrade](https://docs.hephaestus.build/admin/upgrade#stopped-schema-upgrades). Stop every role before the migration. Start all roles on the new release after the migration succeeds.

Before the window, verify the database backup. Allow space for a second copy of the event inbox and its indexes.

The migration removes the GitHub installation ID, the GitLab group path and external headers such as `X-GitHub-*` and `X-Gitlab-*`.
It discards the parts of an incomplete or invalid GitLab webhook proof. Hephaestus keeps the payload and holds the event without a sender.

The upgrade stops before the first change set if a stored event has any of these values:

- An unknown `Hephaestus-*` field, including a known name with a different case.
- A source URL over 2048 characters, a Slack author ID over 255 characters or a producer over 16 characters.
- An empty GitHub item, Outline document ID, Outline collection ID or Slack message source.
- A `traceparent`, `tracestate` or `baggage` value that is not a JSON string.

If this check stops the upgrade, run this read-only query on the database of the previous release.
It lists each event ID and each cause. It shows no payloads or header values.

```sql
SELECT e.id AS event_id, problem.cause
FROM provider_event e
CROSS JOIN LATERAL (VALUES
    ('Unknown Hephaestus field or wrong case', EXISTS (
        SELECT FROM jsonb_object_keys(headers) k
        WHERE k ILIKE 'Hephaestus-%' AND k NOT IN (
            'Hephaestus-Source-Server-Url', 'Hephaestus-Producer', 'Hephaestus-Slack-Source', 'Hephaestus-Slack-Source-Author',
            'Hephaestus-GitHub-Installation-Id', 'Hephaestus-GitHub-Items', 'Hephaestus-Outline-Document', 'Hephaestus-Outline-Collection',
            'Hephaestus-Route', 'Hephaestus-Route-Workspace', 'Hephaestus-Route-Origin', 'Hephaestus-Route-Group-Id',
            'Hephaestus-Route-Group-Path', 'Hephaestus-Route-Registration', 'Hephaestus-Route-Hook',
            'Hephaestus-Route-Project-Id', 'Hephaestus-Route-Lifecycle'))),
    ('Source URL exceeds 2048 characters', length(headers ->> 'Hephaestus-Source-Server-Url') > 2048),
    ('Slack author ID exceeds 255 characters', length(headers ->> 'Hephaestus-Slack-Source-Author') > 255),
    ('Producer exceeds 16 characters', length(headers ->> 'Hephaestus-Producer') > 16),
    ('Empty GitHub item', headers ->> 'Hephaestus-GitHub-Items' ~ '(^|,)(,|$)'),
    ('Empty Outline document ID', headers ->> 'Hephaestus-Outline-Document' = ''),
    ('Empty Outline collection ID', headers ->> 'Hephaestus-Outline-Collection' = ''),
    ('Empty Slack message source', headers ->> 'Hephaestus-Slack-Source' = ''),
    ('traceparent is not a string', jsonb_typeof(headers -> 'traceparent') <> 'string'),
    ('tracestate is not a string', jsonb_typeof(headers -> 'tracestate') <> 'string'),
    ('baggage is not a string', jsonb_typeof(headers -> 'baggage') <> 'string')
) AS problem(cause, found)
WHERE problem.found
ORDER BY e.id, problem.cause;
```

A restore of the same backup does not remove the cause.
Before you retry, check that the query returns no rows.

If the conversion loses a value that it must keep, the migration stops and rolls back that transaction.
If the migration stops, keep every role stopped. Preserve the original data. Report the failure with the event IDs and causes.
Follow [If migration fails](https://docs.hephaestus.build/admin/upgrade#if-migration-fails) before you retry or return to the previous release.
