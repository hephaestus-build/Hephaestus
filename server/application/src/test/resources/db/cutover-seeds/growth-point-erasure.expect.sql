DO $$ BEGIN
    IF NOT EXISTS (
        SELECT FROM public.person_data_request
        WHERE id = '00000000-0000-0000-0000-000000978083' AND state = 'PREVIEW'
          AND selections_json::jsonb = '{"result_mark":{"rows":[]}}'::jsonb
          AND counts_json::jsonb = '{"result_mark":2}'::jsonb
          AND completed_json::jsonb = '{}'::jsonb
    ) THEN
        RAISE EXCEPTION 'The erasure preview must keep the selection and count of result marks.';
    END IF;
END $$;
