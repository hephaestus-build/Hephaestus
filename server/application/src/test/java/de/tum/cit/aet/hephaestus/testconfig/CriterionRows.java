package de.tum.cit.aet.hephaestus.testconfig;

import java.util.Objects;

/** A question of a Workflow, for rows that only point to one. */
public final class CriterionRows {
    private static final String WORKFLOW = "asks-something";

    private CriterionRows() {}

    public static long add(long workspace) {
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("""
                INSERT INTO workflow_head(workspace_id,workflow_key,setting_revision) VALUES (?,?,1)
                ON CONFLICT DO NOTHING
                """, workspace, WORKFLOW);
        return Objects.requireNonNull(owner.queryForObject("""
                INSERT INTO reviews.criterion(workspace_id,workflow_key,answer_form) VALUES (?,?,'DECISION') RETURNING id
                """, Long.class, workspace, WORKFLOW));
    }
}
