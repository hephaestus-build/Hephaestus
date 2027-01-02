package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.reviews.checks.AnswerPeople;
import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerEnd;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerStatus;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.FindingKind;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.FindingSeverity;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.FindingState;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.Interpretation;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewComparisonDTO.ComparedAnswerDTO;
import de.tum.cit.aet.hephaestus.reviews.history.ReviewComparisonDTO.PreviousReviewDTO;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@RequiredArgsConstructor
@Transactional(readOnly = true)
class ReviewComparisonRepository {
    private final JdbcClient jdbc;

    public Optional<Long> item(long workspace, UUID review) {
        return jdbc.sql(
                        "SELECT r.item_id FROM public.review r WHERE r.workspace_id=:ws AND r.id=:review AND r.kind='ITEM' AND "
                                + BoardAudience.REVIEW_R)
                .param("ws", workspace)
                .param("review", review)
                .query(Long.class)
                .optional();
    }

    record Workflow(String key, @Nullable PreviousReviewDTO previous) {}

    /** A run can report a Finding without asking a question. Only its pinned package identifies the Workflow then. */
    public List<Workflow> workflows(long workspace, long item, UUID review) {
        return jdbc.sql("""
                WITH examined AS (
                  SELECT r.id,r.ordered_at,r.completed_at,r.status,k.workflow_key
                  FROM public.review r
                  CROSS JOIN LATERAL (
                    SELECT q.workflow_key FROM reviews.review_coverage s
                    JOIN reviews.criterion q ON q.workspace_id=s.workspace_id AND q.id=s.criterion_id
                    WHERE s.workspace_id=r.workspace_id AND s.review_id=r.id AND s.item_id=r.item_id
                    UNION
                    SELECT a.workflow_version->>'workflow' FROM reviews.finding_version v
                    JOIN public.review_assignment a ON a.workspace_id=v.workspace_id AND a.run_id=v.run_id
                      AND a.review_id=v.review_id
                    WHERE v.workspace_id=r.workspace_id AND v.review_id=r.id AND a.workflow_version->>'workflow' IS NOT NULL
                  ) k
                  WHERE r.workspace_id=:ws AND r.item_id=:item AND r.kind='ITEM'
                    AND\s""" + BoardAudience.REVIEW_R + """

                    AND (r.ordered_at,r.id)<=(SELECT r2.ordered_at,r2.id FROM public.review r2
                      WHERE r2.workspace_id=:ws AND r2.item_id=:item AND r2.id=:review)
                    AND (r.id=:review OR r.completed_at IS NOT NULL)
                )
                SELECT DISTINCT ON (n.workflow_key) n.workflow_key,b.id,b.completed_at FROM examined n
                LEFT JOIN examined b ON b.workflow_key=n.workflow_key AND (b.ordered_at,b.id)<(n.ordered_at,n.id)
                  AND (b.status IN ('COMPLETE','PARTIAL') OR EXISTS (
                    SELECT FROM reviews.review_check c JOIN reviews.criterion q
                      ON q.id=c.criterion_id AND q.workspace_id=c.workspace_id
                    WHERE c.workspace_id=:ws AND c.review_id=b.id AND c.item_id=:item AND q.workflow_key=b.workflow_key))
                WHERE n.id=:review ORDER BY n.workflow_key,b.ordered_at DESC,b.id DESC
                """)
                .param("ws", workspace)
                .param("item", item)
                .param("review", review)
                .query((row, _) -> {
                    var previous = row.getObject(2, UUID.class);
                    return new Workflow(
                            row.getString(1),
                            previous == null
                                    ? null
                                    : new PreviousReviewDTO(
                                            previous, row.getTimestamp(3).toInstant()));
                })
                .list();
    }

    record Subject(
            @Nullable String type,
            @Nullable String key,
            @Nullable Long requirementItem,
            @Nullable String requirementKey) {}

    record Answer(
            UUID id,
            Subject subject,
            @Nullable String requirement,
            ComparedAnswerDTO result,
            @Nullable AnswerEnd end,
            boolean leaving) {}

    record Question(
            String workflow,
            UUID review,
            long criterion,
            long version,
            String key,
            String question,
            @Nullable Answer answer) {}

    public List<Question> questions(long workspace, long item, UUID current, Set<UUID> reviews, QuoteAccess access) {
        return jdbc.sql("""
                SELECT w.workflow_key,s.review_id,s.criterion_id,s.criterion_version_id,w.key,v.question,
                  c.id,c.part_type,c.part_key,c.requirement_item_id,c.requirement_key,c.status,c.option_key,c.value,c.total,
                  CASE WHEN compared.completed_at IS NULL OR c.ended_at<=compared.completed_at THEN c.end_reason END AS end_reason,
                  o.label,o.interpretation,e.quote AS requirement,e.connection_id AS requirement_connection_id,EXISTS (
                """ + AnswerPeople.CHECK_LEAVES + """
                ) AS leaving
                FROM reviews.review_coverage s
                JOIN public.review compared ON compared.workspace_id=s.workspace_id AND compared.id=:current
                  AND compared.item_id=s.item_id AND compared.kind='ITEM'
                JOIN reviews.workflow_version_criterion w ON w.workspace_id=s.workspace_id
                  AND w.workflow_version_id=s.workflow_version_id AND w.criterion_id=s.criterion_id
                JOIN reviews.criterion_version v ON v.workspace_id=s.workspace_id AND v.id=s.criterion_version_id
                LEFT JOIN reviews.review_check c ON c.workspace_id=s.workspace_id AND c.review_id=s.review_id
                  AND c.criterion_id=s.criterion_id AND c.item_id=s.item_id AND NOT EXISTS (
                    SELECT FROM reviews.review_check n WHERE n.workspace_id=c.workspace_id
                      AND n.review_id=c.review_id AND n.replaces_id=c.id)
                LEFT JOIN reviews.answer_option o ON o.workspace_id=c.workspace_id
                  AND o.criterion_version_id=c.criterion_version_id AND o.key=c.option_key
                LEFT JOIN reviews.evidence e ON e.workspace_id=c.workspace_id AND e.check_id=c.id AND e.is_requirement
                WHERE s.workspace_id=:ws AND s.item_id=:item AND s.review_id IN (:reviews)
                ORDER BY w.workflow_key,w.position,c.part_type,c.part_key,c.requirement_item_id,c.requirement_key,c.id
                """)
                .param("ws", workspace)
                .param("item", item)
                .param("reviews", reviews)
                .param("current", current)
                .query((row, _) -> new Question(
                        row.getString("workflow_key"),
                        row.getObject("review_id", UUID.class),
                        row.getLong("criterion_id"),
                        row.getLong("criterion_version_id"),
                        row.getString("key"),
                        row.getString("question"),
                        answer(row, access)))
                .list();
    }

    private static @Nullable Answer answer(ResultSet row, QuoteAccess access) throws SQLException {
        var id = row.getObject("id", UUID.class);
        if (id == null) return null;
        var source = row.getObject("requirement_item_id", Long.class);
        boolean leaving = row.getBoolean("leaving");
        var end = row.getString("end_reason");
        var interpretation = row.getString("interpretation");
        return new Answer(
                id,
                new Subject(
                        row.getString("part_type"),
                        row.getString("part_key"),
                        source,
                        row.getString("requirement_key")),
                leaving ? null : ReviewAnswersRepository.requirement(row, access),
                new ComparedAnswerDTO(
                        AnswerStatus.valueOf(row.getString("status")),
                        row.getString("option_key"),
                        row.getString("label"),
                        interpretation == null ? null : Interpretation.valueOf(interpretation),
                        number(row.getBigDecimal("value")),
                        number(row.getBigDecimal("total"))),
                end == null ? null : AnswerEnd.valueOf(end),
                leaving);
    }

    private static @Nullable BigDecimal number(@Nullable BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros();
    }

    record Finding(
            String workflow,
            UUID review,
            UUID id,
            UUID version,
            FindingKind kind,
            FindingState state,
            @Nullable FindingSeverity severity,
            String statement,
            @Nullable String type,
            @Nullable String key) {
        Finding saying(String words) {
            return new Finding(workflow, review, id, version, kind, state, severity, words, type, key);
        }
    }

    /** A decision has no Review of its own. It belongs to the preceding version until the next examination. */
    public List<Finding> findings(long workspace, long item, Set<UUID> reviews, QuoteAccess access) {
        return jdbc.sql("""
                SELECT DISTINCT ON (k.workflow_key,v.review_id,f.id) k.workflow_key,v.review_id,f.id,f.kind,
                  decided.id AS version_id,decided.state,decided.severity,decided.statement,e.item_id,e.connection_id,e.part_type,e.part_key
                FROM reviews.finding f JOIN reviews.finding_version v ON v.workspace_id=f.workspace_id AND v.finding_id=f.id
                CROSS JOIN LATERAL (
                  SELECT a.workflow_version->>'workflow' AS workflow_key FROM public.review_assignment a
                  WHERE a.workspace_id=v.workspace_id AND a.run_id=v.run_id AND a.review_id=v.review_id
                  UNION
                  SELECT q.workflow_key FROM reviews.check_finding l JOIN reviews.review_check c
                    ON c.workspace_id=l.workspace_id AND c.id=l.check_id
                  JOIN reviews.criterion q ON q.workspace_id=c.workspace_id AND q.id=c.criterion_id
                  WHERE l.workspace_id=v.workspace_id AND l.finding_version_id=v.id AND c.review_id=v.review_id
                ) k
                JOIN LATERAL (
                  SELECT d.* FROM reviews.finding_version d WHERE d.workspace_id=v.workspace_id AND d.finding_id=f.id
                    AND d.number>=v.number AND NOT EXISTS (SELECT FROM reviews.finding_version next
                      WHERE next.workspace_id=v.workspace_id AND next.finding_id=f.id AND next.review_id IS NOT NULL
                        AND next.number>v.number AND next.number<=d.number)
                  ORDER BY d.number DESC LIMIT 1
                ) decided ON true
                LEFT JOIN reviews.evidence e ON e.workspace_id=f.workspace_id AND e.finding_version_id=decided.id AND e.is_subject
                WHERE f.workspace_id=:ws AND f.item_id=:item AND v.review_id IN (:reviews)
                  AND k.workflow_key IS NOT NULL AND NOT EXISTS (
                """ + AnswerPeople.FINDING_LEAVES + ") ORDER BY k.workflow_key,v.review_id,f.id,v.number DESC")
                .param("ws", workspace)
                .param("item", item)
                .param("reviews", reviews)
                .query((row, _) -> {
                    var severity = row.getString("severity");
                    boolean open = access.mayQuote(
                            row.getObject("item_id", Long.class), row.getObject("connection_id", Long.class));
                    return new Finding(
                            row.getString("workflow_key"),
                            row.getObject("review_id", UUID.class),
                            row.getObject("id", UUID.class),
                            row.getObject("version_id", UUID.class),
                            FindingKind.valueOf(row.getString("kind")),
                            FindingState.valueOf(row.getString("state")),
                            severity == null ? null : FindingSeverity.valueOf(severity),
                            row.getString("statement"),
                            open ? row.getString("part_type") : null,
                            open ? row.getString("part_key") : null);
                })
                .list();
    }
}
