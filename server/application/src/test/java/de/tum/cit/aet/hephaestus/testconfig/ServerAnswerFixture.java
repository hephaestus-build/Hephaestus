package de.tum.cit.aet.hephaestus.testconfig;

import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;

public final class ServerAnswerFixture {
    private ServerAnswerFixture() {}

    /** A personal attempt of a review request that links {@code run}; it names a workspace when it works for one. */
    public static UUID mentorAttempt(
            JdbcTemplate owner, long account, long reviewed, @Nullable Long workspaceId, UUID run) {
        Long item = owner.queryForObject(
                """
                INSERT INTO item(workspace_id, kind, source_id, created_at) VALUES (?, 'test.item', ?, now())
                RETURNING id
                """, Long.class, reviewed, ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        UUID review = UUID.randomUUID();
        owner.update("""
                INSERT INTO review(id, workspace_id, item_id, item_kind, kind, item_version, origin, ordered_at,
                    version_kind, audience)
                VALUES (?, ?, ?, 'test.item', 'ITEM', 'test:1', 'REQUEST', now(), 'ITEM_REVISION', 'PERSONAL')
                """, review, reviewed, item);
        UUID request = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_request(id, account_id, kind, event_id, review_id, workspace_id, version, state,
                    opened_at, deadline, owner_kind)
                VALUES (?, ?, 'REVIEW', ?, ?, ?, 1, 'RUNNING', now(), now() + interval '2 hours', 'PERSONAL')
                """, request, account, UUID.randomUUID(), review, reviewed);
        UUID attempt = UUID.randomUUID();
        owner.update("""
                INSERT INTO mentor_attempt(id, account_id, request_id, request_version, work_class, state, claims,
                    lease_epoch, due_at, deadline, created_at, owner_kind, workspace_id, run_id)
                VALUES (?, ?, ?, 1, 'BACKGROUND', 'QUEUED', 0, 0, now(), now() + interval '2 hours', now(), 'PERSONAL',
                    ?, ?)
                """, attempt, account, request, workspaceId, run);
        return attempt;
    }
}
