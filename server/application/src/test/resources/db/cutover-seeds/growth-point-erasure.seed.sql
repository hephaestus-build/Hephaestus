WITH inventory AS (
    SELECT CASE WHEN to_regclass('public.growth_point') IS NOT NULL
        THEN '{"growth_point":1,"result_mark":2}'::jsonb
        ELSE '{"result_mark":2}'::jsonb END AS counts
)
INSERT INTO public.person_data_request (id, state, created_at, expires_at, version,
    selections_json, counts_json, completed_json)
SELECT '00000000-0000-0000-0000-000000978083', 'PREVIEW', now(), now() + interval '1 day', 0,
    CASE WHEN jsonb_exists(counts, 'growth_point') THEN '{"growth_point":{"rows":[]},"result_mark":{"rows":[]}}'
        ELSE '{"result_mark":{"rows":[]}}' END, counts::text, '{}'
FROM inventory;
