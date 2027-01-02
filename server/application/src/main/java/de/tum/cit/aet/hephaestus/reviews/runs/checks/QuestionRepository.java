package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.TimeUuidCursor;
import de.tum.cit.aet.hephaestus.reviews.checks.AnswerPeople;
import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerEnd;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.AnswerStatus;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.FindingKind;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.FindingSeverity;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.InconclusiveReason;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewAnswersDTO.Interpretation;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Scope;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads the answers to one question and the findings that stand, newest first. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class QuestionRepository {
    private static final String CHECKS = """
        SELECT c.id,c.review_id,v.created_at AS reviewed_at,c.item_id,c.part_type,c.part_key,c.status,c.inconclusive_reason,c.value,c.total,
            c.occurred_at,c.end_reason,q.question,k.unit,o.label,o.interpretation
        FROM %s reviews.review_check c %s
        JOIN public.review v ON v.id=c.review_id AND v.workspace_id=c.workspace_id AND v.origin<>'TRIAL'
          AND\s""" + BoardAudience.REVIEW_V + """
        JOIN reviews.criterion k ON k.id=c.criterion_id AND k.workspace_id=c.workspace_id
        JOIN reviews.criterion_version q ON q.id=c.criterion_version_id AND q.workspace_id=c.workspace_id
        LEFT JOIN reviews.answer_option o ON o.criterion_version_id=c.criterion_version_id AND o.key=c.option_key
          AND o.workspace_id=c.workspace_id
        WHERE c.workspace_id=:workspace AND %s
          AND NOT EXISTS (
        """ + AnswerPeople.CHECK_LEAVES + ")";

    private static final String QUESTION_PAGE = """
          AND (CAST(:at AS timestamptz) IS NULL OR (c.occurred_at,c.id)<(CAST(:at AS timestamptz),CAST(:id AS uuid)))
        ORDER BY c.occurred_at DESC,c.id DESC LIMIT :limit
        """;

    private static final String ACTIVE = """
        FROM reviews.finding f
        JOIN LATERAL (SELECT * FROM reviews.finding_version a WHERE a.finding_id=f.id AND a.workspace_id=f.workspace_id
            ORDER BY a.number DESC LIMIT 1) n ON n.state='ACTIVE'
        JOIN LATERAL (SELECT a.review_id FROM reviews.finding_version a WHERE a.finding_id=f.id
            AND a.workspace_id=f.workspace_id AND a.review_id IS NOT NULL ORDER BY a.number DESC LIMIT 1) said ON true
        JOIN public.review v ON v.id=said.review_id AND v.workspace_id=f.workspace_id AND v.origin<>'TRIAL'
          AND\s""" + BoardAudience.REVIEW_V + """
        """;
    private static final String OPEN = """
        WHERE f.workspace_id=:workspace AND f.duplicate_of_id IS NULL AND n.recorded_at>=CAST(:since AS timestamptz)
          AND NOT EXISTS (
        """ + AnswerPeople.FINDING_LEAVES + ") ";

    List<ReviewAnswerCounts.OnItem> openByItem(long workspace, Instant since) {
        return jdbc.sql("SELECT f.item_id, count(*) " + ACTIVE + OPEN
                        + " AND v.audience='OPERATIONAL' GROUP BY f.item_id")
                .param("workspace", workspace)
                .param("since", Timestamp.from(since))
                .query((row, _) -> new ReviewAnswerCounts.OnItem(row.getLong(1), row.getLong(2)))
                .list();
    }

    private static final String FINDINGS = """
        SELECT f.id,f.item_id,f.kind,n.id AS version_id,n.statement,n.severity,n.recorded_at,said.review_id,
            named.entries,explained.any AS explains_check
        """ + ACTIVE + """
        CROSS JOIN LATERAL (SELECT EXISTS (SELECT FROM reviews.check_finding l
            WHERE l.finding_version_id=n.id AND l.workspace_id=n.workspace_id) AS any) explained
        CROSS JOIN LATERAL (SELECT ARRAY(
            SELECT e.learning_entry_id FROM reviews.finding_basis b JOIN public.learning_entry_version_view e
              ON e.id=b.learning_entry_version_id AND e.workspace_id=b.workspace_id
              WHERE b.finding_version_id=n.id AND b.workspace_id=n.workspace_id
            UNION SELECT r.learning_entry_id FROM reviews.finding_learning r
              WHERE r.finding_version_id=n.id AND r.workspace_id=n.workspace_id
            UNION SELECT unnest(links.based_on||links.relevant_to) FROM reviews.check_finding l
              JOIN reviews.review_check c ON c.id=l.check_id AND c.workspace_id=l.workspace_id
              JOIN reviews.criterion_version q ON q.id=c.criterion_version_id AND q.workspace_id=c.workspace_id
        """ + CriterionAnswersRepository.QUESTION + """
              WHERE l.finding_version_id=n.id AND l.workspace_id=n.workspace_id) AS entries) named
        """ + OPEN + """
          AND (CAST(:at AS timestamptz) IS NULL OR (n.recorded_at,f.id)<(CAST(:at AS timestamptz),CAST(:id AS uuid)))
          AND (CAST(:entries AS bigint[]) IS NULL OR named.entries && CAST(:entries AS bigint[])) %s
        """
            + " ORDER BY n.recorded_at DESC,f.id DESC LIMIT :limit";
    private static final String ABOUT_MINE = """
         AND EXISTS (SELECT FROM mine JOIN reviews.check_finding l ON l.check_id=mine.check_id AND l.workspace_id=:workspace
           WHERE l.finding_version_id=n.id)
        """;

    private final JdbcClient jdbc;

    /** @param label the name of the chosen option, in the words of its time */
    record Answer(
            UUID check,
            UUID review,
            Instant reviewedAt,
            long item,
            @Nullable String partType,
            @Nullable String partKey,
            String question,
            AnswerStatus status,
            @Nullable InconclusiveReason inconclusive,
            @Nullable String label,
            @Nullable Interpretation interpretation,
            @Nullable BigDecimal value,
            @Nullable BigDecimal total,
            @Nullable String unit,
            Instant occurredAt,
            @Nullable AnswerEnd end) {}

    /** @param entries what the finding names, and what the question of an answer names that it explains */
    record Finding(
            UUID id,
            UUID version,
            UUID review,
            long item,
            FindingKind kind,
            String statement,
            @Nullable FindingSeverity severity,
            Set<Long> entries,
            boolean explainsCheck,
            Instant recordedAt) {}

    List<Answer> answers(
            long workspace,
            long reader,
            Scope scope,
            long criterion,
            Instant since,
            @Nullable TimeUuidCursor after,
            int limit) {
        boolean mine = scope.mine();
        return page(
                        (mine ? CriterionAnswersRepository.OF_PERSON : "")
                                + CHECKS.formatted(
                                        mine ? "mine JOIN" : "",
                                        mine ? "ON c.id=mine.check_id" : "",
                                        "c.criterion_id=:criterion AND c.occurred_at>=CAST(:since AS timestamptz)"
                                                + within(scope, "c"))
                                + QUESTION_PAGE,
                        workspace,
                        reader,
                        scope,
                        since,
                        after,
                        limit)
                .param("criterion", criterion)
                .query(QuestionRepository::answer)
                .list();
    }

    /** Only direct reviews of this pull request on the same connection. A comment is separate work. */
    List<Long> reviewChildren(long workspace, long item) {
        return jdbc.sql("""
                SELECT DISTINCT l.item_id FROM public.item_connection_view l
                JOIN public.current_item child ON child.workspace_id=l.workspace_id
                    AND child.id=l.item_id AND child.connection_id=l.connection_id AND child.acting
                JOIN public.current_item parent ON parent.workspace_id=l.workspace_id
                    AND parent.id=l.parent_item_id AND parent.connection_id=l.connection_id AND parent.acting
                WHERE l.workspace_id=:workspace AND l.parent_item_id=:item
                    AND parent.kind='github.pull_request' AND child.kind='github.pull_request_review'
                """)
                .param("workspace", workspace)
                .param("item", item)
                .query((row, _) -> row.getLong("item_id"))
                .list();
    }

    private static final String OWN_ITEM = """
         c.item_id=ANY(CAST(:items AS bigint[])) AND (NOT :currentOnly OR c.ended_at IS NULL) AND EXISTS (SELECT FROM reviews.check_person p
        """ + AnswerPeople.ACCOUNT + """
          WHERE p.workspace_id=c.workspace_id AND p.check_id=c.id AND who.account_id=:account)
        """;

    // Resolve the cursor inside the same visible answers. If access to its row ends, the page is empty.
    private static final String ITEM_PAGE = """
        WITH own AS (%s), ranked AS (
            SELECT own.*, CASE WHEN NOT :currentOnly THEN 0
                WHEN interpretation='NOT_MET' THEN 3 WHEN interpretation='PARTLY_MET' THEN 2
                WHEN status='INCONCLUSIVE' THEN 1 ELSE 0 END AS priority
            FROM own)
        SELECT * FROM ranked
        WHERE CAST(:id AS uuid) IS NULL OR (priority,reviewed_at,review_id,id) <
            (SELECT priority,reviewed_at,review_id,id FROM ranked WHERE id=:id AND reviewed_at=CAST(:at AS timestamptz))
        ORDER BY priority DESC,reviewed_at DESC,review_id DESC,id DESC LIMIT :limit
        """.formatted(CHECKS.formatted("", "", OWN_ITEM));

    List<Answer> onItem(
            long workspace,
            long reader,
            Set<Long> items,
            boolean currentOnly,
            @Nullable TimeUuidCursor after,
            int limit) {
        return jdbc.sql(ITEM_PAGE)
                .param("currentOnly", currentOnly)
                .param("workspace", workspace)
                .param("account", reader)
                .param("items", items.toArray(Long[]::new))
                .param("at", after == null ? null : Timestamp.from(after.at()))
                .param("id", after == null ? null : after.id())
                .param("limit", limit)
                .query(QuestionRepository::answer)
                .list();
    }

    private static Answer answer(ResultSet row, int index) throws SQLException {
        return new Answer(
                row.getObject("id", UUID.class),
                row.getObject("review_id", UUID.class),
                row.getTimestamp("reviewed_at").toInstant(),
                row.getLong("item_id"),
                row.getString("part_type"),
                row.getString("part_key"),
                row.getString("question"),
                AnswerStatus.valueOf(row.getString("status")),
                named(InconclusiveReason.class, row, "inconclusive_reason"),
                row.getString("label"),
                named(Interpretation.class, row, "interpretation"),
                row.getBigDecimal("value"),
                row.getBigDecimal("total"),
                row.getString("unit"),
                row.getTimestamp("occurred_at").toInstant(),
                named(AnswerEnd.class, row, "end_reason"));
    }

    /** @param entries only the findings that name one of them, or null for all */
    List<Finding> findings(
            long workspace,
            long reader,
            Scope scope,
            @Nullable Set<Long> entries,
            Instant since,
            @Nullable TimeUuidCursor after,
            int limit) {
        return page(
                        (scope.mine() ? CriterionAnswersRepository.OF_PERSON : "")
                                + FINDINGS.formatted((scope.mine() ? ABOUT_MINE : "") + within(scope, "f")),
                        workspace,
                        reader,
                        scope,
                        since,
                        after,
                        limit)
                .param("entries", entries == null ? null : entries.toArray(Long[]::new))
                .query((row, _) -> new Finding(
                        row.getObject("id", UUID.class),
                        row.getObject("version_id", UUID.class),
                        row.getObject("review_id", UUID.class),
                        row.getLong("item_id"),
                        FindingKind.valueOf(row.getString("kind")),
                        row.getString("statement"),
                        named(FindingSeverity.class, row, "severity"),
                        Set.of((Long[]) row.getArray("entries").getArray()),
                        row.getBoolean("explains_check"),
                        row.getTimestamp("recorded_at").toInstant()))
                .list();
    }

    /** The entries that a question or a finding can name, also the archived ones. */
    List<Long> entries(long workspace) {
        return jdbc.sql("""
                        SELECT id FROM public.learning_entry_view
                        WHERE workspace_id=:workspace AND current_version_id IS NOT NULL
                        """)
                .param("workspace", workspace)
                .query((row, _) -> row.getLong("id"))
                .list();
    }

    private static String within(Scope scope, String work) {
        return scope.parentItem() == null ? "" : CheckSummaryRepository.IN_PARENT.formatted(work);
    }

    private JdbcClient.StatementSpec page(
            String sql,
            long workspace,
            long reader,
            Scope scope,
            Instant since,
            @Nullable TimeUuidCursor after,
            int limit) {
        return jdbc.sql(sql)
                .param("workspace", workspace)
                .param("account", reader)
                .param("parent", scope.parentItem())
                .param("since", Timestamp.from(since))
                .param("at", after == null ? null : Timestamp.from(after.at()))
                .param("id", after == null ? null : after.id())
                .param("limit", limit);
    }

    private static <E extends Enum<E>> @Nullable E named(Class<E> type, ResultSet row, String column)
            throws SQLException {
        var name = row.getString(column);
        return name == null ? null : Enum.valueOf(type, name);
    }
}
