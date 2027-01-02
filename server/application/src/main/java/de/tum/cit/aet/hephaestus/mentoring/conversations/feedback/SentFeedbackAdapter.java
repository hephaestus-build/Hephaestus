package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.response.FeedbackResponseRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackUsefulness;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.SentFeedback;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY, readOnly = true)
class SentFeedbackAdapter implements SentFeedback {
    /** The comments {@code p} on the work that the tool confirmed, each with the version {@code v} that it told. */
    static final String ON_WORK = """
        FROM public.feedback_delivery p
        JOIN public.finding_version_view v ON v.workspace_id=p.workspace_id AND v.id=p.finding_version_id
          AND v.item_id=p.item_id AND v.finding_id=p.problem_id AND p.place='WORK' AND p.state='SAID'
          AND p.receipt IS NOT NULL AND p.delivered_at IS NOT NULL
        """;

    private static final String COMMENTS =
            "SELECT v.id,p.account_id,p.delivered_at " + ON_WORK + " WHERE p.workspace_id=:ws AND ";

    private final JdbcClient jdbc;
    private final FeedbackResponseRepository responses;

    @Override
    public List<Comment> comments(long workspace, Collection<UUID> findingVersions) {
        return jdbc.sql(COMMENTS + "p.finding_version_id=ANY(:versions)")
                .param("ws", workspace)
                .param("versions", findingVersions.toArray(UUID[]::new))
                .query(SentFeedbackAdapter::comment)
                .list();
    }

    @Override
    public List<Comment> comments(long workspace, Instant from, Instant to) {
        return jdbc.sql(COMMENTS + "p.delivered_at>=:from AND p.delivered_at<:to")
                .param("ws", workspace)
                .param("from", Timestamp.from(from))
                .param("to", Timestamp.from(to))
                .query(SentFeedbackAdapter::comment)
                .list();
    }

    @Override
    public List<Answer> lastAnswers(long workspace, Collection<UUID> findingVersions) {
        if (findingVersions.isEmpty()) return List.of();
        return responses.findCurrent(workspace, findingVersions).stream()
                .filter(last -> !last.cleared())
                .map(last -> new Answer(
                        last.target(),
                        last.resolution() == null ? null : FeedbackResolution.valueOf(last.resolution()),
                        last.usefulness() == null ? null : FeedbackUsefulness.valueOf(last.usefulness())))
                .toList();
    }

    @Override
    public Set<Long> activeItems(long workspace, Instant cutoff) {
        return jdbc.sql("""
                SELECT p.item_id FROM public.feedback_delivery p
                WHERE p.workspace_id=:ws AND (p.delivered_at>:cutoff OR p.state='SAYING')
                UNION
                SELECT v.item_id FROM public.finding_response a
                JOIN public.finding_version_view v ON v.workspace_id=a.workspace_id AND v.id=a.finding_id
                WHERE a.workspace_id=:ws AND a.created_at>:cutoff
                """)
                .param("ws", workspace)
                .param("cutoff", Timestamp.from(cutoff))
                .query((row, _) -> row.getLong(1))
                .set();
    }

    private static Comment comment(ResultSet row, int number) throws SQLException {
        return new Comment(
                row.getObject("id", UUID.class),
                row.getObject("account_id", Long.class),
                row.getTimestamp("delivered_at").toInstant());
    }
}
