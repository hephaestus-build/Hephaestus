package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.AnswerPeople;
import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Conclusion;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Disagreement;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Question;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads the answers about the work of one person, by their question. One without an expectation only informs, so it is not here. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class CriterionAnswersRepository {
    /**
     * Starts with the answers of the person. Without MATERIALIZED, PostgreSQL can start with the question
     * and then reads each answer of the workspace.
     */
    static final String OF_PERSON = """
        WITH mine AS MATERIALIZED (
          SELECT p.check_id FROM reviews.check_person p WHERE p.workspace_id=:workspace AND p.account_id=:account
          UNION
          SELECT p.check_id FROM public.standing_link_view i
            JOIN public.provider_user_view u ON u.server_id=i.server_id AND u.provider_user_key=i.provider_user_key
              AND u.provider_team_id=i.provider_team_id
            JOIN reviews.check_person p ON p.provider_user_id=u.id AND p.workspace_id=:workspace
            WHERE i.account_id=:account)
        """;

    static final String MINE =
            OF_PERSON + """
        SELECT c.id,c.review_id,c.item_id,c.recorded_at,c.ended_at,c.end_reason,c.criterion_version_id,
            q.question,o.label,o.interpretation,c.criterion_id,v.origin,
            (SELECT min(e.recorded_at) FROM reviews.review_check e WHERE e.workspace_id=c.workspace_id
              AND e.review_id=c.review_id AND e.criterion_id=c.criterion_id AND e.item_id=c.item_id) AS reviewed_at
        FROM mine JOIN reviews.review_check c ON c.id=mine.check_id AND c.workspace_id=:workspace
        JOIN public.review v ON v.id=c.review_id AND v.workspace_id=c.workspace_id AND v.origin<>'TRIAL'
        JOIN reviews.criterion_version q ON q.id=c.criterion_version_id AND q.workspace_id=c.workspace_id
        LEFT JOIN reviews.answer_option o ON o.criterion_version_id=c.criterion_version_id AND o.key=c.option_key
          AND o.workspace_id=c.workspace_id
        WHERE c.criterion_id IN (:criteria) AND c.status<>'NOT_APPLICABLE' AND q.expectation IS NOT NULL AND NOT EXISTS (
        """ + AnswerPeople.CHECK_LEAVES + ") AND " + BoardAudience.REVIEW_V + " AND ";

    /** The links of the question version {@code q}, and whether a workflow in use asks the question. */
    static final String QUESTION = """
         CROSS JOIN LATERAL (SELECT
            ARRAY(SELECT e.learning_entry_id FROM reviews.criterion_basis s
              JOIN public.learning_entry_version_view e ON e.id=s.learning_entry_version_id AND e.workspace_id=s.workspace_id
              WHERE s.criterion_version_id=q.id AND s.workspace_id=q.workspace_id
              GROUP BY e.learning_entry_id ORDER BY min(s.ordinal)) AS based_on,
            ARRAY(SELECT r.learning_entry_id FROM reviews.criterion_learning r
              WHERE r.criterion_version_id=q.id AND r.workspace_id=q.workspace_id) AS relevant_to,
            EXISTS (SELECT FROM reviews.workflow_version_criterion l JOIN public.workflow_head h
              ON h.active_version_id=l.workflow_version_id AND h.workspace_id=l.workspace_id
              WHERE l.criterion_id=q.criterion_id AND l.workspace_id=q.workspace_id) AS asked) links
        """;

    private final JdbcClient jdbc;

    /**
     * @param label null when the review could not answer
     * @param reviewed when the review answered. A correction is later and keeps this time.
     */
    record Row(
            UUID check,
            UUID review,
            long item,
            Instant at,
            boolean stands,
            boolean corrected,
            long question,
            String words,
            @Nullable String label,
            @Nullable String interpretation,
            long criterion,
            String origin,
            Instant reviewed) {
        boolean problem() {
            return "NOT_MET".equals(interpretation);
        }

        /** Whether the work itself gave rise to the review. What somebody asked for shows no habit. */
        boolean occasioned() {
            return !origin.equals("REQUEST") && !origin.equals("BACKFILL");
        }
    }

    /** The answers that stand now, newest first. */
    List<Row> standing(long workspace, long account, Collection<Long> criteria) {
        return rows(workspace, account, criteria, "c.ended_at IS NULL", List.of());
    }

    /** The questions that {@link #standing} gives a problem for that is not older than {@code since}. */
    Set<Long> unmet(long workspace, long account, Instant since) {
        return Set.copyOf(jdbc.sql("SELECT DISTINCT a.criterion_id FROM (" + MINE + """
                c.ended_at IS NULL AND c.recorded_at>=CAST(:since AS timestamptz) AND o.interpretation='NOT_MET') a
                """)
                .param("workspace", workspace)
                .param("account", account)
                .param("since", Timestamp.from(since))
                .query(Long.class)
                .list());
    }

    /** These answers, also when they no longer stand. */
    List<Row> written(long workspace, long account, Collection<Long> criteria, Collection<UUID> checks) {
        return rows(workspace, account, criteria, "c.id = ANY(CAST(:checks AS uuid[]))", checks);
    }

    private List<Row> rows(
            long workspace, long account, Collection<Long> criteria, String which, Collection<UUID> checks) {
        return jdbc.sql(MINE + "c.criterion_id IN (:criteria) AND " + which + " ORDER BY c.recorded_at DESC,c.id")
                .param("workspace", workspace)
                .param("account", account)
                .param("criteria", criteria)
                .param("checks", checks.toArray(UUID[]::new))
                .query((row, _) -> row(row))
                .list();
    }

    private static Row row(ResultSet row) throws SQLException {
        return new Row(
                row.getObject("id", UUID.class),
                row.getObject("review_id", UUID.class),
                row.getLong("item_id"),
                row.getTimestamp("recorded_at").toInstant(),
                row.getTimestamp("ended_at") == null,
                "CORRECTED".equals(row.getString("end_reason")),
                row.getLong("criterion_version_id"),
                row.getString("question"),
                row.getString("label"),
                row.getString("interpretation"),
                row.getLong("criterion_id"),
                row.getString("origin"),
                row.getTimestamp("reviewed_at").toInstant());
    }

    /** The findings that explain each of these answers and that nobody withdrew. */
    Map<UUID, List<Conclusion>> conclusions(long workspace, Collection<UUID> checks) {
        record Linked(UUID check, Conclusion finding) {}
        return jdbc
                .sql("""
                SELECT l.check_id,f.id,a.id AS version_id,a.statement FROM reviews.check_finding l
                JOIN reviews.finding_version a ON a.id=l.finding_version_id AND a.workspace_id=l.workspace_id
                JOIN reviews.finding f ON f.id=a.finding_id AND f.workspace_id=a.workspace_id
                JOIN LATERAL (SELECT n.state FROM reviews.finding_version n
                    WHERE n.finding_id=f.id AND n.workspace_id=f.workspace_id ORDER BY n.number DESC LIMIT 1) now ON true
                WHERE l.workspace_id=:workspace AND l.check_id = ANY(CAST(:checks AS uuid[]))
                  AND now.state<>'WITHDRAWN' AND NOT EXISTS (
                """ + AnswerPeople.FINDING_LEAVES + ") ORDER BY l.check_id,f.id,a.number")
                .param("workspace", workspace)
                .param("checks", checks.toArray(UUID[]::new))
                .query((row, _) -> new Linked(
                        row.getObject(1, UUID.class),
                        new Conclusion(
                                row.getObject(2, UUID.class),
                                row.getObject(3, UUID.class),
                                row.getString("statement"))))
                .list()
                .stream()
                .collect(
                        Collectors.groupingBy(Linked::check, Collectors.mapping(Linked::finding, Collectors.toList())));
    }

    /**
     * Of these question versions, the ones that the workflow now asks with other words, and since when they exist. A
     * practice with a better name or help also gives its question a new version, and that one asks the same.
     */
    Map<Long, Instant> changed(long workspace, Collection<Long> questions) {
        var changed = new HashMap<Long, Instant>();
        jdbc.sql("""
                SELECT old.id,now.created_at FROM reviews.criterion_version old
                JOIN reviews.criterion_version now ON now.criterion_id=old.criterion_id
                  AND now.workspace_id=old.workspace_id AND now.number>old.number
                JOIN reviews.workflow_version_criterion l ON l.criterion_version_id=now.id AND l.workspace_id=now.workspace_id
                JOIN public.workflow_head h ON h.active_version_id=l.workflow_version_id AND h.workspace_id=l.workspace_id
                WHERE old.workspace_id=:workspace AND old.id = ANY(CAST(:questions AS bigint[]))
                  AND (now.question,now.expectation,now.applies_when,now.instructions)
                    IS DISTINCT FROM (old.question,old.expectation,old.applies_when,old.instructions)
                """)
                .param("workspace", workspace)
                .param("questions", questions.toArray(Long[]::new))
                .query(row -> {
                    changed.put(row.getLong(1), row.getTimestamp(2).toInstant());
                });
        return changed;
    }

    Map<Long, Question> questions(long workspace, Collection<Long> versions) {
        var questions = new HashMap<Long, Question>();
        jdbc.sql("SELECT q.id,q.criterion_id,q.question,links.* FROM reviews.criterion_version q" + QUESTION
                        + " WHERE q.workspace_id=:workspace AND q.id = ANY(CAST(:versions AS bigint[]))")
                .param("workspace", workspace)
                .param("versions", versions.toArray(Long[]::new))
                .query(row -> {
                    questions.put(row.getLong("id"), question(row));
                });
        return questions;
    }

    static Question question(ResultSet row) throws SQLException {
        return new Question(
                row.getLong("criterion_id"),
                row.getString("question"),
                List.of((Long[]) row.getArray("based_on").getArray()),
                Set.of((Long[]) row.getArray("relevant_to").getArray()),
                row.getBoolean("asked"));
    }

    private static final String NO_LONGER_A_CLAIM = """
        (SELECT n.state FROM reviews.finding_version n WHERE n.finding_id=a.finding_id AND n.workspace_id=a.workspace_id
          ORDER BY n.number DESC LIMIT 1)='WITHDRAWN'
        """;

    /** Writes one dispute for each finding that explains one of these answers of the person, or for the answer. */
    void disagree(long workspace, long account, Collection<UUID> checks, @Nullable String reason, Instant at) {
        jdbc.sql(OF_PERSON + """
                INSERT INTO reviews.dispute(id,workspace_id,check_id,finding_version_id,about,reason,created_by_id,created_at)
                SELECT gen_random_uuid(),:workspace,t.check_id,t.version_id,
                    CASE WHEN t.version_id IS NULL THEN 'ANSWER' ELSE 'CLAIM' END,:reason,:account,CAST(:at AS timestamptz)
                FROM (SELECT DISTINCT CASE WHEN l.id IS NULL THEN mine.check_id END AS check_id,l.id AS version_id
                    FROM mine LEFT JOIN LATERAL (SELECT a.id FROM reviews.check_finding k
                        JOIN reviews.finding_version a ON a.id=k.finding_version_id AND a.workspace_id=k.workspace_id
                        WHERE k.check_id=mine.check_id AND k.workspace_id=:workspace AND NOT
                """ + NO_LONGER_A_CLAIM + """
                        ) l ON true
                    WHERE mine.check_id = ANY(CAST(:checks AS uuid[]))) t
                WHERE NOT EXISTS (SELECT FROM reviews.dispute d WHERE d.workspace_id=:workspace
                    AND d.created_by_id=:account AND d.decision IS NULL
                    AND (d.check_id=t.check_id OR d.finding_version_id=t.version_id))
                """)
                .param("workspace", workspace)
                .param("account", account)
                .param("checks", checks.toArray(UUID[]::new))
                .param("reason", reason, Types.VARCHAR)
                .param("at", Timestamp.from(at))
                .update();
    }

    void agree(long workspace, long account, Collection<UUID> checks) {
        jdbc.sql("""
                DELETE FROM reviews.dispute d WHERE d.workspace_id=:workspace AND d.created_by_id=:account
                  AND d.decision IS NULL AND (d.check_id = ANY(CAST(:checks AS uuid[]))
                    OR d.finding_version_id IN (SELECT k.finding_version_id FROM reviews.check_finding k
                      WHERE k.workspace_id=:workspace AND k.check_id = ANY(CAST(:checks AS uuid[]))))
                """)
                .param("workspace", workspace)
                .param("account", account)
                .param("checks", checks.toArray(UUID[]::new))
                .update();
    }

    /** What the person says against these answers or a finding that explains them, and no admin decided about. */
    Map<UUID, Disagreement> disagreements(long workspace, long account, Collection<UUID> checks) {
        var said = new HashMap<UUID, Disagreement>();
        jdbc.sql("""
                SELECT c.id,max(d.created_at) AS at,
                    (array_agg(d.reason ORDER BY d.created_at DESC) FILTER (WHERE d.reason IS NOT NULL))[1] AS reason
                FROM unnest(CAST(:checks AS uuid[])) AS c(id)
                JOIN reviews.dispute d ON d.workspace_id=:workspace AND d.created_by_id=:account AND d.decision IS NULL
                  AND (d.check_id=c.id OR d.finding_version_id IN (SELECT k.finding_version_id
                    FROM reviews.check_finding k WHERE k.workspace_id=:workspace AND k.check_id=c.id))
                GROUP BY c.id
                """)
                .param("workspace", workspace)
                .param("account", account)
                .param("checks", checks.toArray(UUID[]::new))
                .query(row -> {
                    said.put(
                            row.getObject("id", UUID.class),
                            new Disagreement(row.getTimestamp("at").toInstant(), row.getString("reason")));
                });
        return said;
    }

    record Found(long account, long criterion, UUID check) {}

    /** For each person and question, one problem that this review stored at {@code at}. */
    List<Found> found(long workspace, UUID review, Instant at) {
        return jdbc.sql("""
                SELECT DISTINCT ON (who.account_id,c.criterion_id) who.account_id,c.criterion_id,c.id
                FROM reviews.review_check c
                JOIN public.review v ON v.id=c.review_id AND v.workspace_id=c.workspace_id AND v.origin<>'TRIAL'
                JOIN reviews.answer_option o ON o.criterion_version_id=c.criterion_version_id AND o.key=c.option_key
                  AND o.workspace_id=c.workspace_id AND o.interpretation='NOT_MET'
                JOIN reviews.check_person p ON p.check_id=c.id AND p.workspace_id=c.workspace_id
                """ + AnswerPeople.ACCOUNT + """
                WHERE c.workspace_id=:workspace AND c.review_id=:review AND c.ended_at IS NULL
                  AND c.recorded_at=CAST(:at AS timestamptz)
                ORDER BY who.account_id,c.criterion_id,c.id
                """)
                .param("workspace", workspace)
                .param("review", review)
                .param("at", Timestamp.from(at))
                .query((row, _) -> new Found(row.getLong(1), row.getLong(2), row.getObject(3, UUID.class)))
                .list();
    }
}
