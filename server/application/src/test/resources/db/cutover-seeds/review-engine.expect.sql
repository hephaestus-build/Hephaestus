DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM practice_version WHERE workspace_id = 978600 AND id = 978605
                   AND workflow_version_id IS NULL AND workflow_practice_key IS NULL)
        OR EXISTS (SELECT FROM workflow_version WHERE workspace_id = 978600 AND runtime_package IS NULL) THEN
        RAISE EXCEPTION 'The practice must run the default workflow, and its earlier package must be gone.';
    END IF;
    IF (SELECT array_agg(concat_ws('/', right(m.review_id::text, 1), m.state, m.reason, p.status, p.reason, p.about)
                         ORDER BY m.review_id)
        FROM review_item m
        JOIN review_practice p ON (p.workspace_id, p.review_id, p.practice_id) = (m.workspace_id, m.review_id, m.practice_id)
        WHERE m.workspace_id = 978600)
        IS DISTINCT FROM ARRAY['1/JUDGED/DONE/AUTHOR',
                               '2/WITHHELD/EARLIER_RESULT/WITHHELD/EARLIER_RESULT/AUTHOR',
                               '3/WITHHELD/CANCELLED/WITHHELD/CANCELLED/AUTHOR'] THEN
        RAISE EXCEPTION 'A review that used an earlier result must say so, and the others must stay as they were.';
    END IF;
    IF NOT EXISTS (SELECT FROM result WHERE workspace_id = 978600 AND outcome = 'MET' AND facts IS NULL) THEN
        RAISE EXCEPTION 'The finished result must stay, without facts that nobody recorded.';
    END IF;
    IF (SELECT array_agg(concat_ws('/', right(review_id::text, 1), account_id, role) ORDER BY review_id)
        FROM review_person WHERE workspace_id = 978600)
        IS DISTINCT FROM ARRAY['1/978601/AUTHOR', '2/978601/AUTHOR']
        OR EXISTS (SELECT FROM review_item WHERE workspace_id = 978600 AND jsonb_exists(detail, 'developerId')) THEN
        RAISE EXCEPTION 'Each review must name its person in one place, and never an account that is gone.';
    END IF;
END
$$;
