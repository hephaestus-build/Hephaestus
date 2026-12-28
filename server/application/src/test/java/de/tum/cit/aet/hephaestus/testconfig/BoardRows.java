package de.tum.cit.aet.hephaestus.testconfig;

import java.util.Objects;

/** A captured board, written as the owner of the tables because no route stores one without a submission. */
public final class BoardRows {
    private BoardRows() {}

    /** The id of a new board of the workspace. */
    public static long board(long workspaceId) {
        return Objects.requireNonNull(PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "INSERT INTO captured_work(workspace_id, kind, source_key, created_at)"
                                + " VALUES (?, 'design.board', gen_random_uuid(), now()) RETURNING id",
                        Long.class,
                        workspaceId));
    }
}
