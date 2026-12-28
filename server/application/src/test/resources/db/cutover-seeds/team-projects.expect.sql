-- Nothing of the team stays, and everything of the members' boards and of the pull request does.
DO $$
DECLARE
    stored record;
    gone boolean;
BEGIN
    FOR stored IN SELECT table_name FROM information_schema.tables
        WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
    LOOP
        -- The words of a member's evidence copy say "goes" too, because each review has the same copy.
        CONTINUE WHEN stored.table_name = 'person_evidence_copy';
        EXECUTE format('SELECT EXISTS (SELECT FROM public.%I kept WHERE to_jsonb(kept)::text ~ ''"goes|\\\\x676f6573'')',
            stored.table_name) INTO gone;
        IF gone THEN
            RAISE EXCEPTION 'The upgrade kept a row of the team in %', stored.table_name;
        END IF;
    END LOOP;

    IF (SELECT array_agg(id ORDER BY id) FROM thread_message WHERE workspace_id = 979800)
        IS DISTINCT FROM (SELECT array_agg(id ORDER BY id) FROM feedback_thread_resolution WHERE workspace_id = 979800) THEN
        RAISE EXCEPTION 'The upgrade left a thread without its message, or a message without its thread';
    END IF;

    IF (SELECT array_agg(concat_ws('/', right(id::text, 2), audience, stop_reason, feedback_producer) ORDER BY id)
        FROM review WHERE workspace_id = 979800)
        IS DISTINCT FROM ARRAY['14/BOARD/BOARD_REVIEWS_OFF/MENTOR', '15/BOARD/BOARD_REVIEWS_OFF/MENTOR',
                               '16/PERSONAL/BOARD_REVIEWS_OFF/MENTOR'] THEN
        RAISE EXCEPTION 'The upgrade did not keep the reviews of the members and only those';
    END IF;
    IF (SELECT array_agg(concat_ws('/', right(id::text, 2), outcome, feedback_producer_reason) ORDER BY id)
        FROM review_job WHERE workspace_id = 979800)
        IS DISTINCT FROM ARRAY['44/BOARD_REVIEWS_OFF/NOT_REQUESTED', '45/BOARD_REVIEWS_OFF/NOT_REQUESTED',
                               '46/BOARD_REVIEWS_OFF/NOT_REQUESTED'] THEN
        RAISE EXCEPTION 'The upgrade did not keep the jobs of the members, or their codes have the earlier names';
    END IF;
    IF (SELECT array_agg(right(id::text, 2) ORDER BY id) FROM result WHERE workspace_id = 979800)
        IS DISTINCT FROM ARRAY['34', '35', '36']
        OR (SELECT count(*) FROM problem WHERE workspace_id = 979800) <> 3
        OR (SELECT count(*) FROM review_item WHERE workspace_id = 979800) <> 3
        OR (SELECT count(*) FROM review_practice WHERE workspace_id = 979800) <> 3
        OR (SELECT array_agg(body) FROM feedback WHERE workspace_id = 979800) IS DISTINCT FROM ARRAY['stays']
        OR EXISTS (SELECT FROM review_feedback WHERE workspace_id = 979800 AND audience <> 'PERSON') THEN
        RAISE EXCEPTION 'The upgrade did not keep the results and the feedback of the members and only those';
    END IF;
    IF (SELECT array_agg(id ORDER BY id) FROM item WHERE workspace_id = 979800)
        IS DISTINCT FROM ARRAY[979803, 979804, 979805, 979806]::bigint[] THEN
        RAISE EXCEPTION 'The upgrade did not remove the board of the team and only that';
    END IF;
    -- A running server may already have removed the erased copies, so only a copy that kept its words is wrong.
    IF EXISTS (SELECT FROM person_evidence_copy WHERE workspace_id = 979800
        AND right(id::text, 1) IN ('1', '2', '3') AND (state <> 'ERASED' OR payload ? 'words')) THEN
        RAISE EXCEPTION 'The upgrade left the evidence of a team review';
    END IF;
    IF (SELECT array_agg(concat_ws('/', id, workspace_id) ORDER BY id) FROM captured_work WHERE workspace_id = 979800)
        IS DISTINCT FROM ARRAY['979804/979800', '979805/979800']
        OR (SELECT count(DISTINCT source_key) FROM captured_work WHERE workspace_id = 979800) <> 2
        OR (SELECT array_agg(account_id ORDER BY id) FROM captured_version WHERE workspace_id = 979800)
            IS DISTINCT FROM ARRAY[979801, 979802]::bigint[] THEN
        RAISE EXCEPTION 'The boards of two members became one, or a version lost its sender';
    END IF;
    IF EXISTS (SELECT FROM practice p JOIN practice_version v ON v.id = p.current_version_id WHERE p.id IN (979801, 979803)
        AND concat_ws('/', p.kind, v.definition #>> '{reads,contract}', v.definition #> '{reads,sources}')
            <> 'design.board/3.3.0/[{"need": "REQUIRED", "source": "design.work.elements"}]') THEN
        RAISE EXCEPTION 'A practice for a board does not read the board under the contract of this release';
    END IF;
    IF (SELECT v.definition #>> '{reads,contract}' FROM practice_version v WHERE v.id = 979802) <> '3.1.0' THEN
        RAISE EXCEPTION 'The practice for a pull request got another contract';
    END IF;
    IF (SELECT array_agg(concat_ws('/', id, status, payload IS NULL) ORDER BY id) FROM account_export
        WHERE account_id IN (979801, 979802)) IS DISTINCT FROM ARRAY['979801/EXPIRED/t', '979802/READY/f'] THEN
        RAISE EXCEPTION 'The upgrade did not end the data export of the member of the team and only that';
    END IF;
    IF NOT (SELECT board_reviews_enabled FROM workspace WHERE id = 979800) THEN
        RAISE EXCEPTION 'The workspace lost its choice about boards';
    END IF;
END $$;
