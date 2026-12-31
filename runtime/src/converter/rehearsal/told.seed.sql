-- Invented rows on the schema after the chain: feedback that an answer told, feedback on the work, and one model call.
-- The keys to an item and a membership are not needed here, so the block skips their checks.
SET session_replication_role = replica;
INSERT INTO account (id, display_name, status) VALUES (9814, 'Invented Dee', 'UNCLAIMED');
-- The first person is still a member; the second left.
INSERT INTO membership (workspace_id, account_id, left_at) VALUES (9801, 9811, NULL), (9802, 9811, NULL), (9801, 9812, now());
INSERT INTO review (id, workspace_id, item_id, item_kind, origin, audience, version_kind, status, ordered_at, completed_at) VALUES
    ('00000000-0000-4000-8000-0000000098e1', 9801, 9871, 'scm.pull_request', 'EVENT', 'OPERATIONAL', 'ITEM_REVISION', 'COMPLETE', now(), now());
INSERT INTO feedback (id, workspace_id, review_id, person_account_id, destination, state, audience, reviewed_item_id, item_id, item_kind, delivered_at) VALUES
    ('00000000-0000-4000-8000-0000000098e2', 9801, '00000000-0000-4000-8000-0000000098e1', 9812, 'CONVERSATION', 'DELIVERED', 'PRIVATE', 9871, NULL, NULL, now()),
    ('00000000-0000-4000-8000-0000000098e3', 9801, '00000000-0000-4000-8000-0000000098e1', 9812, 'ON_WORK', 'DELIVERED', 'OPEN', 9871, 9871, 'scm.pull_request', now());
-- Told in an answer; told in an answer that the person removed since, so only the turn is known; a comment on the work.
INSERT INTO feedback_copy (id, workspace_id, feedback_id, kind, position, chat_state, chat_write_started_at, chat_posted_at, conversation_entry_id, conversation_turn_id) VALUES
    ('00000000-0000-4000-8000-0000000098e4', 9801, '00000000-0000-4000-8000-0000000098e2', 'CHAT_TURN', 0, 'POSTED', now(), now(), '00000000-0000-4000-8000-0000000098da', '00000000-0000-4000-8000-0000000098c4'),
    ('00000000-0000-4000-8000-0000000098e5', 9801, '00000000-0000-4000-8000-0000000098e2', 'CHAT_TURN', 1, 'FAILED', now(), NULL, NULL, '00000000-0000-4000-8000-0000000098c4'),
    ('00000000-0000-4000-8000-0000000098e6', 9801, '00000000-0000-4000-8000-0000000098e3', 'SUMMARY', 0, NULL, NULL, NULL, NULL, NULL);
INSERT INTO llm_usage_event (id, workspace_id, job_type, source_type, source_id, occurred_at, started_at, model_kind, pricing_state, initial_pricing_state, cost_usd, funding_source, call_state, run_id, lease_epoch) VALUES
    ('00000000-0000-4000-8000-0000000098f1', 9801, 'CONVERSATION', 'CONVERSATION_TURN', '00000000-0000-4000-8000-0000000098c4', now(), now(), 'CHAT', 'PRICED', 'PRICED', 0.25, 'INSTANCE', 'SETTLED', '00000000-0000-4000-8000-0000000098b4', 1);
RESET session_replication_role;
