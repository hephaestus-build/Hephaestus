package de.tum.cit.aet.hephaestus.reviews.history;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.AnswerPeople;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.ReviewCheckCountsDTO;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@Transactional(readOnly = true)
@RequiredArgsConstructor
class ItemQuestions {
    private final JdbcClient jdbc;

    /** The same review can correct an answer. A later review does not change this review's record. */
    static final String VISIBLE_ANSWER = """
        NOT EXISTS (SELECT FROM reviews.review_check n WHERE n.workspace_id=c.workspace_id
            AND n.review_id=c.review_id AND n.replaces_id=c.id)
        AND NOT EXISTS (
        """ + AnswerPeople.CHECK_LEAVES + ")";

    public Map<UUID, ReviewCheckCountsDTO> counts(long workspace, Collection<UUID> reviews) {
        return jdbc
                .sql("""
                SELECT c.review_id,
                    count(*) FILTER (WHERE o.interpretation='MET') AS met,
                    count(*) FILTER (WHERE o.interpretation='PARTLY_MET') AS partly_met,
                    count(*) FILTER (WHERE o.interpretation='NOT_MET') AS not_met,
                    count(*) FILTER (WHERE c.status='NOT_APPLICABLE') AS does_not_apply,
                    count(*) FILTER (WHERE c.status='INCONCLUSIVE') AS inconclusive,
                    count(*) FILTER (WHERE c.status='ANSWERED' AND o.interpretation IS NULL) AS answered
                FROM reviews.review_check c
                JOIN public.review v ON v.workspace_id=c.workspace_id AND v.id=c.review_id
                  AND v.audience='OPERATIONAL' AND v.kind='ITEM'
                LEFT JOIN reviews.answer_option o ON o.workspace_id=c.workspace_id
                  AND o.criterion_version_id=c.criterion_version_id AND o.key=c.option_key AND c.status='ANSWERED'
                WHERE c.workspace_id=:workspace AND c.review_id IN (:reviews) AND\s""" + VISIBLE_ANSWER + """
                 GROUP BY c.review_id
                """)
                .param("workspace", workspace)
                .param("reviews", reviews)
                .query((row, number) -> Map.entry(
                        row.getObject("review_id", UUID.class),
                        new ReviewCheckCountsDTO(
                                row.getInt("met"),
                                row.getInt("partly_met"),
                                row.getInt("not_met"),
                                row.getInt("does_not_apply"),
                                row.getInt("inconclusive"),
                                row.getInt("answered"))))
                .list()
                .stream()
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
    }

    /** Count answers separately from omissions. A question can have several of each on the same item. */
    public List<ItemReviews.Question> of(long workspace, long item, Set<UUID> reviews) {
        return jdbc.sql("""
                SELECT g.review_id,k.workflow_key,g.workflow_version_id,q.question,
                    a.answered,a.not_applicable,a.inconclusive,
                    ARRAY(SELECT DISTINCT n.reason FROM reviews.review_not_checked n
                          WHERE n.workspace_id=g.workspace_id AND n.review_id=g.review_id
                            AND n.item_id=g.item_id AND n.criterion_id=g.criterion_id
                          ORDER BY n.reason) AS omissions
                FROM reviews.review_coverage g
                JOIN public.review v ON v.workspace_id=g.workspace_id AND v.id=g.review_id
                  AND v.audience='OPERATIONAL' AND v.origin<>'TRIAL'
                JOIN reviews.criterion k ON k.workspace_id=g.workspace_id AND k.id=g.criterion_id
                JOIN reviews.criterion_version q ON q.workspace_id=g.workspace_id AND q.id=g.criterion_version_id
                CROSS JOIN LATERAL (
                    SELECT count(*) FILTER (WHERE c.status='ANSWERED') AS answered,
                           count(*) FILTER (WHERE c.status='NOT_APPLICABLE') AS not_applicable,
                           count(*) FILTER (WHERE c.status='INCONCLUSIVE') AS inconclusive
                    FROM reviews.review_check c
                    WHERE c.workspace_id=g.workspace_id AND c.review_id=g.review_id
                      AND c.item_id=g.item_id AND c.criterion_id=g.criterion_id AND\s""" + VISIBLE_ANSWER + """
                ) a
                WHERE g.workspace_id=:workspace AND g.item_id=:item AND g.review_id IN (:reviews)
                ORDER BY v.ordered_at DESC,v.id::text DESC,k.workflow_key,g.criterion_id
                """)
                .param("workspace", workspace)
                .param("item", item)
                .param("reviews", reviews)
                .query((row, number) -> new ItemReviews.Question(
                        row.getObject("review_id", UUID.class),
                        row.getString("workflow_key"),
                        row.getLong("workflow_version_id"),
                        row.getString("question"),
                        row.getInt("answered"),
                        row.getInt("not_applicable"),
                        row.getInt("inconclusive"),
                        List.of((String[]) row.getArray("omissions").getArray())))
                .list();
    }
}
