package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.AnswerPeople;
import de.tum.cit.aet.hephaestus.reviews.checks.BoardAudience;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckSummaries.Scope;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Question;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Reads what the checks that stand say about each piece of work, by their question. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class CheckSummaryRepository {
    static final String IN_PARENT = """
         AND %s.item_id IN (SELECT l.item_id FROM public.item_connection_view l
           WHERE l.workspace_id=:workspace AND l.parent_item_id=:parent)
        """;
    /** The words and the links of the question, as the newest of the rows asks it. */
    private static final String ASKED = """
         JOIN reviews.criterion_version q ON q.id=one.version AND q.workspace_id=:workspace
        """ + CriterionAnswersRepository.QUESTION;

    private static final String CHECKED = """
            FROM %s reviews.review_check c %s
            JOIN public.review v ON v.id=c.review_id AND v.workspace_id=c.workspace_id AND v.origin<>'TRIAL'
              AND\s""" + BoardAudience.REVIEW_V + """

            JOIN reviews.criterion_version a ON a.id=c.criterion_version_id AND a.workspace_id=c.workspace_id
              AND a.expectation IS NOT NULL
            LEFT JOIN reviews.answer_option o ON o.criterion_version_id=c.criterion_version_id AND o.key=c.option_key
              AND o.workspace_id=c.workspace_id
            WHERE c.workspace_id=:workspace AND c.ended_at IS NULL AND c.occurred_at>=CAST(:since AS timestamptz) %s
              AND NOT EXISTS (
        """ + AnswerPeople.CHECK_LEAVES + """
            )
        """;

    List<ReviewAnswerCounts.OnItem> byItem(long workspace, Instant since) {
        return jdbc.sql("SELECT c.item_id, count(DISTINCT c.criterion_id) "
                        + CHECKED.formatted("", "", " AND v.audience='OPERATIONAL'") + " GROUP BY c.item_id")
                .param("workspace", workspace)
                .param("since", Timestamp.from(since))
                .query((row, _) -> new ReviewAnswerCounts.OnItem(row.getLong(1), row.getLong(2)))
                .list();
    }

    private static final String PIECES =
            """
        SELECT one.*,q.question,links.*
        FROM (SELECT c.item_id,c.criterion_id,bool_or(c.status='INCONCLUSIVE') AS inconclusive,
                max(c.occurred_at) AS occurred_at,max(c.criterion_version_id) AS version,
                avg(CASE o.interpretation WHEN 'MET' THEN 1 WHEN 'PARTLY_MET' THEN 0.5 WHEN 'NOT_MET' THEN 0 END) AS score
        """ + CHECKED + """
            GROUP BY c.item_id,c.criterion_id) one
        """ + ASKED + " ORDER BY one.occurred_at DESC,one.item_id DESC";
    private static final String LEFT_OUT = """
        SELECT one.*,q.question,links.*
        FROM (SELECT n.item_id,n.criterion_id,max(g.criterion_version_id) AS version FROM reviews.review_not_checked n
            JOIN public.review v ON v.id=n.review_id AND v.workspace_id=n.workspace_id AND v.origin<>'TRIAL'
              AND\s""" + BoardAudience.REVIEW_V + """

            JOIN reviews.review_coverage g ON g.review_id=n.review_id AND g.criterion_id=n.criterion_id
              AND g.item_id=n.item_id AND g.workspace_id=n.workspace_id
            JOIN reviews.criterion_version a ON a.id=g.criterion_version_id AND a.workspace_id=g.workspace_id
              AND a.expectation IS NOT NULL
            WHERE n.workspace_id=:workspace AND n.reason<>'CORRECTION_STANDS'
              AND v.ordered_at>=CAST(:since AS timestamptz) %s
            GROUP BY n.item_id,n.criterion_id) one
        """ + ASKED;

    private final JdbcClient jdbc;

    /**
     * @param at when the work that the newest answer is about happened
     * @param score the mean, or null when no answer decided it
     */
    record Piece(
            Question question,
            long item,
            Instant at,
            @Nullable Double score,
            boolean inconclusive) {}

    static String pieces(Scope scope) {
        return (scope.mine() ? CriterionAnswersRepository.OF_PERSON : "")
                + PIECES.formatted(
                        scope.mine() ? "mine JOIN" : "",
                        scope.mine() ? "ON c.id=mine.check_id" : "",
                        scope.parentItem() == null ? "" : IN_PARENT.formatted("c"));
    }

    static String leftOut(Scope scope) {
        return LEFT_OUT.formatted(scope.parentItem() == null ? "" : IN_PARENT.formatted("n"));
    }

    /** One for each question and piece of work, newest first. */
    List<Piece> pieces(long workspace, long reader, Scope scope, Instant since) {
        return jdbc.sql(pieces(scope))
                .param("workspace", workspace)
                .param("account", reader)
                .param("parent", scope.parentItem())
                .param("since", Timestamp.from(since))
                .query((row, _) -> {
                    var score = row.getBigDecimal("score");
                    return new Piece(
                            CriterionAnswersRepository.question(row),
                            row.getLong("item_id"),
                            row.getTimestamp("occurred_at").toInstant(),
                            score == null ? null : score.doubleValue(),
                            row.getBoolean("inconclusive"));
                })
                .list();
    }

    record LeftOut(Question question, long item) {}

    /** The work of which a review left out something that the question asks about. */
    List<LeftOut> leftOut(long workspace, Scope scope, Instant since) {
        return jdbc.sql(leftOut(scope))
                .param("workspace", workspace)
                .param("parent", scope.parentItem())
                .param("since", Timestamp.from(since))
                .query((row, _) -> new LeftOut(CriterionAnswersRepository.question(row), row.getLong("item_id")))
                .list();
    }
}
