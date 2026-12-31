-- Invented people and one invented workspace for the other files of this folder.
INSERT INTO account (id, display_name, status) VALUES
    (9811, 'Invented Ada', 'ACTIVE'), (9812, 'Invented Ben', 'ACTIVE'), (9813, 'Invented Cy', 'ACTIVE'), (9818, 'Invented Hal', 'ACTIVE');
INSERT INTO workspace (id, slug, display_name, account_login, account_type, status) VALUES
    (9801, 'stored-work', 'Stored work', 'stored-work', 'ORG', 'ACTIVE'), (9803, 'stored-practices', 'Stored practices', 'stored-practices', 'ORG', 'ACTIVE');
-- A goal without a chosen workspace, one with the workspace of its last save, one with an earlier choice, and a blank one.
INSERT INTO personal_goal (account_id, goal_id, words, revision, workspace_id, workspace_revision) VALUES
    (9811, '00000000-0000-4000-8000-000000009811', 'Write smaller pull requests.', 3, NULL, NULL),
    (9812, '00000000-0000-4000-8000-000000009812', 'Ask earlier.', 2, 9801, 2),
    (9813, '00000000-0000-4000-8000-000000009813', 'Read more tests.', 5, 9801, 4),
    (9818, '00000000-0000-4000-8000-000000009818', E'\t\n', 1, NULL, NULL);
