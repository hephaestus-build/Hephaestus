-- The part of the person whose erasure is complete is gone and marked, with the file list of the commits that named them
-- as author or co-author. Every other person's part and every other file list stays.
DO $$
BEGIN
    IF EXISTS (
        WITH expected (id, message, author_id, author_email, committer_id, committer_email, text_erased, author_erased,
                       committer_erased, files) AS (
            VALUES (985101::bigint, '', NULL::bigint, NULL, 985012::bigint, 'live@example.test', true, true, false, 0::bigint),
                   (985102, '', 985012, 'live@example.test', 985012, 'live@example.test', true, false, false, 0),
                   (985103, 'Committed by another', 985012, 'live@example.test', NULL, NULL, false, false, true, 1),
                   (985104, '', NULL, NULL, 985012, 'live@example.test', true, true, false, 1),
                   (985105, 'Live', 985012, 'live@example.test', 985012, 'live@example.test', false, false, false, 1),
                   (985106, '', 985012, 'live@example.test', 985012, 'live@example.test', true, false, false, 0),
                   (985107, 'No committer', 985012, 'live@example.test', NULL, NULL, false, false, true, 0)),
        actual AS (
            SELECT c.id, c.message::text, c.author_id, c.author_email::text, c.committer_id, c.committer_email::text,
                   c.authored_text_erased, c.author_erased, c.committer_erased,
                   (SELECT count(*) FROM commit_file_change f WHERE f.commit_id = c.id)
            FROM git_commit c WHERE c.id BETWEEN 985101 AND 985107)
        (SELECT * FROM actual EXCEPT ALL SELECT * FROM expected)
        UNION ALL
        (SELECT * FROM expected EXCEPT ALL SELECT * FROM actual)) THEN
        RAISE EXCEPTION 'A seeded commit kept a part of the erased person, or lost a part of somebody else';
    END IF;
    IF (SELECT string_agg(commit_id || ' ' || role || ' ' || COALESCE(user_id::text, '-'), ', ' ORDER BY commit_id, role)
        FROM commit_contributor WHERE commit_id BETWEEN 985101 AND 985107) IS DISTINCT FROM '985102 AUTHOR 985012' THEN
        RAISE EXCEPTION 'The contributors of the seeded commits are not the people who were never erased';
    END IF;
END
$$;
