DO $$
BEGIN
    -- The change set of the review engine ends the open trial.
    IF (SELECT array_agg(replace(concat_ws('/', right(id::text, 1), kind, origin, status, stop_reason, report),
                                 'CANCELLED/ENGINE_CHANGED', 'QUEUED') ORDER BY id)
        FROM review WHERE workspace_id=975601 AND item_id=975601)
        IS DISTINCT FROM ARRAY['1/TRIAL/TRIAL/QUEUED', '2/TRIAL/TRIAL/PARTIAL/RESULT_WITHHELD',
                               '3/TRIAL/TRIAL/COMPLETE/{}', '4/ITEM/REQUEST/COMPLETE'] THEN
        RAISE EXCEPTION 'The upgrade did not keep the trials and the requested review apart';
    END IF;
END $$;
