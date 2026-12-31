-- Commits of the previous release, which kept no mark of what an erasure removed. The erasure of person 985011 is
-- complete, and person 985012 was never erased. A sync wrote the first three commits again after the erasure: 985101
-- names the erased person as author, 985102 as co-author and 985103 as committer. Commit 985104 is what an erasure left,
-- and 985105 names no erased person. No capture read 985106, which has no message.
-- No workspace uses the repository, so no server asks GitHub about these commits.
-- EarlierErasedCommitsMigrationTest has the cases of an erasure that has not finished.
INSERT INTO identity_provider (type, server_url) VALUES ('GITHUB', 'https://github.com')
ON CONFLICT (type, server_url) DO NOTHING;
DO $$
BEGIN
    -- The upgrade moves GitHub's repositories to a schema of their own.
    EXECUTE format($insert$
        INSERT INTO %s (id, native_id, provider_id, name, name_with_owner, is_archived, is_disabled, is_private, visibility)
        SELECT 985001, 985001, id, 'erased-commits', 'erased-commits/erased-commits', false, false, false, 'PUBLIC'
        FROM identity_provider WHERE type = 'GITHUB' AND server_url = 'https://github.com'
        $insert$, coalesce(to_regclass('public.repository'), to_regclass('github.repository')));
END
$$;
INSERT INTO "user" (id, native_id, provider_id, login, type)
SELECT person.id, person.id, p.id, person.login, 'USER'
FROM (VALUES (985011, 'erased-commits-erased'), (985012, 'erased-commits-live')) AS person(id, login)
JOIN identity_provider p ON p.type = 'GITHUB' AND p.server_url = 'https://github.com';
INSERT INTO git_commit (id, repository_id, sha, message, author_id, author_email, committer_id, committer_email,
                        git_details_captured_at, authored_at, committed_at, additions, deletions, changed_files)
SELECT id, 985001, lpad(id::text, 40, '0'), message, author, author_email, committer, committer_email,
       CASE WHEN id < 985106 THEN now() END, now(), now(), 1, 0, 1
FROM (VALUES
    (985101, 'Written again', 985011, 'erased@example.test', 985012, 'live@example.test'),
    (985102, 'Written together', 985012, 'live@example.test', 985012, 'live@example.test'),
    (985103, 'Committed by another', 985012, 'live@example.test', 985011, 'erased@example.test'),
    (985104, '', NULL, NULL, 985012, 'live@example.test'),
    (985105, 'Live', 985012, 'live@example.test', 985012, 'live@example.test'),
    (985106, '', 985012, 'live@example.test', 985012, 'live@example.test')
) AS written(id, message, author, author_email, committer, committer_email);
INSERT INTO commit_contributor (commit_id, user_id, role, name, email, ordinal)
VALUES (985102, 985012, 'AUTHOR', 'Live', 'live@example.test', 0),
       (985102, 985011, 'CO_AUTHOR', 'Erased', 'erased@example.test', 1);
INSERT INTO identity_restriction (id, provider_id, provider_user_key, kind)
SELECT '00000000-0000-4000-8000-000000985011'::uuid, id, '985011', 'ERASED'
FROM identity_provider WHERE type = 'GITHUB' AND server_url = 'https://github.com';
DO $$
DECLARE
    keeps_marks boolean := EXISTS (
        SELECT FROM information_schema.columns
        WHERE table_schema = 'public' AND table_name = 'git_commit' AND column_name = 'author_erased');
BEGIN
    IF keeps_marks THEN
        -- A release that already has the marks writes them itself. Its triggers remove what each mark covers.
        UPDATE git_commit SET author_erased = true WHERE id IN (985101, 985104);
        UPDATE git_commit SET authored_text_erased = true WHERE id IN (985102, 985106);
        UPDATE git_commit SET committer_erased = true WHERE id = 985103;
        DELETE FROM commit_contributor WHERE commit_id = 985102 AND role = 'CO_AUTHOR';
    END IF;
    INSERT INTO commit_file_change (commit_id, filename, change_type, additions, deletions, changes)
    SELECT id, 'src/file-' || id, 'MODIFIED', 1, 0, 1 FROM git_commit
    WHERE id BETWEEN 985101 AND 985105 AND NOT (keeps_marks AND id IN (985101, 985102));
END
$$;
