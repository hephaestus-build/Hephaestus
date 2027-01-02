package de.tum.cit.aet.hephaestus.reviews.review;

import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** The scope of the Review and the subjects it could not check. Both belong to the transaction that admits the answers. */
@Repository
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ReviewCoverage {
    private final JdbcClient jdbc;
    private final JsonMapper json;

    public record Question(long criterionId, long criterionVersionId, boolean complete, int notSelected) {}

    public record Unchecked(
            long criterionId,
            @Nullable String partType,
            @Nullable String partKey,
            @Nullable Long requirementItem,
            @Nullable String requirementKey,
            String reason,
            @Nullable UUID correctedCheckId) {}

    public void record(
            long workspace, UUID review, long item, long workflowVersion, String version, List<Question> questions) {
        jdbc.sql("""
                INSERT INTO reviews.review_coverage(workspace_id,review_id,criterion_id,item_id,criterion_version_id,
                    workflow_version_id,item_version,complete,not_selected)
                SELECT :workspace,:review,"criterionId",:item,"criterionVersionId",:workflowVersion,:version,complete,
                    "notSelected"
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r("criterionId" bigint,"criterionVersionId" bigint,
                    complete boolean,"notSelected" integer)
                """)
                .param("workspace", workspace)
                .param("review", review)
                .param("item", item)
                .param("workflowVersion", workflowVersion)
                .param("version", version)
                .param("rows", json.writeValueAsString(questions))
                .update();
    }

    /** A correction can refer to a Check that moved during admission, so it must already have its new identity. */
    public void unchecked(long workspace, UUID review, long item, List<Unchecked> subjects) {
        if (subjects.isEmpty()) return;
        jdbc.sql("""
                INSERT INTO reviews.review_not_checked(workspace_id,review_id,criterion_id,item_id,part_type,part_key,
                    requirement_item_id,requirement_key,reason,corrected_check_id)
                SELECT :workspace,:review,"criterionId",:item,"partType","partKey","requirementItem","requirementKey",
                    reason,"correctedCheckId"
                FROM jsonb_to_recordset(cast(:rows AS jsonb)) AS r("criterionId" bigint,"partType" text,"partKey" text,
                    "requirementItem" bigint,"requirementKey" text,reason text,"correctedCheckId" uuid)
                """)
                .param("workspace", workspace)
                .param("review", review)
                .param("item", item)
                .param("rows", json.writeValueAsString(subjects))
                .update();
    }
}
