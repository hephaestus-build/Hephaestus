DO $$
BEGIN
    IF (SELECT array_agg(id ORDER BY id) FROM item WHERE workspace_id=974450) IS DISTINCT FROM ARRAY[974451,974452]::bigint[]
        OR NOT EXISTS (SELECT FROM item WHERE id=974452 AND parent_id=974451)
        OR (SELECT array_agg(id) FROM review WHERE workspace_id=974450)
            IS DISTINCT FROM ARRAY['00000000-0000-4000-8000-000000974462']::uuid[] THEN
        RAISE EXCEPTION 'The upgrade must keep the pull request review and its parent repository';
    END IF;
    IF EXISTS (SELECT FROM result WHERE workspace_id=974450 AND review_id<>'00000000-0000-4000-8000-000000974462')
        OR EXISTS (SELECT FROM problem WHERE workspace_id=974450)
        OR EXISTS (SELECT FROM review_practice WHERE workspace_id=974450 AND review_id<>'00000000-0000-4000-8000-000000974462')
        OR EXISTS (SELECT FROM review_item WHERE workspace_id=974450 AND item_id<>974452)
        OR EXISTS (SELECT FROM review_step WHERE workspace_id=974450)
        OR EXISTS (SELECT FROM review_job WHERE workspace_id=974450)
        OR EXISTS (SELECT FROM agent_run WHERE workspace_id=974450) THEN
        RAISE EXCEPTION 'The upgrade left data from the repository review';
    END IF;
    IF (SELECT array_agg(kind::text) FROM review_schedule WHERE workspace_id=974450) IS DISTINCT FROM ARRAY['scm.pull_request']
        OR (SELECT array_agg(concat_ws('/', kind, status, pause_reason)) FROM review_batch WHERE workspace_id=974450)
            IS DISTINCT FROM ARRAY['scm.pull_request/PAUSED/BUDGET_EXHAUSTED'] THEN
        RAISE EXCEPTION 'The upgrade must keep only the schedule and paused batch for pull requests';
    END IF;
    IF EXISTS (SELECT FROM practice WHERE id=974455) OR EXISTS (SELECT FROM practice_version WHERE id=974456)
        OR NOT EXISTS (SELECT FROM practice p JOIN practice_version v ON p.current_version_id=v.id
            WHERE p.id=974453 AND v.id=974454 AND v.meaning_key=974454 AND NOT v.definition ? 'scan'
              AND practice_definition_complete(v.definition)
              AND NOT practice_definition_complete(v.definition || '{"scan":null}'::jsonb)
              AND v.review_digest=practice_review_digest(v.definition)) THEN
        RAISE EXCEPTION 'The upgrade did not retain the valid item practice without the scan declaration';
    END IF;
END $$;
