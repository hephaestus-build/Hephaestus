package de.tum.cit.aet.hephaestus.reviews.checks;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.SentFeedback;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** What people answered to the comments on the work, for staff. */
@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
@NamedInterface(name = "check", propagate = false)
@Transactional(readOnly = true)
public class CheckCommunicationRepository {
    /** An answer to the version of the Finding that explains the Check. */
    public record Answer(UUID checkId, UUID findingVersionId) {}

    private record Disputed(UUID findingVersion, long person) {}

    private final JdbcClient jdbc;
    private final SentFeedback sent;

    /**
     * A cleared answer supersedes an earlier one. A disagreement is an open Dispute of the person who was told, and
     * everyone who can read the review reads it.
     */
    public List<Answer> matchingAnswers(long ws, Collection<UUID> checks, String signal, int limit) {
        var explained = jdbc.sql("""
                SELECT l.check_id,v.id FROM reviews.check_finding l
                JOIN public.finding_version_view v ON v.workspace_id=l.workspace_id AND v.id=l.finding_version_id
                """ + SharedFeedback.SHARED + """
                WHERE l.workspace_id=:ws AND l.check_id=ANY(:checks) AND NOT v.leaving ORDER BY l.check_id,v.id
                """)
                .param("ws", ws)
                .param("checks", checks.toArray(UUID[]::new))
                .query((row, _) -> new Answer(row.getObject(1, UUID.class), row.getObject(2, UUID.class)))
                .list();
        if (explained.isEmpty()) return List.of();
        var comments = sent.comments(
                ws, explained.stream().map(Answer::findingVersionId).collect(Collectors.toSet()));
        var told = comments.stream().map(SentFeedback.Comment::findingVersion).collect(Collectors.toSet());
        var matching = new HashSet<UUID>();
        for (var answer : sent.lastAnswers(ws, told))
            if (matches(answer, signal)) matching.add(answer.findingVersion());
        if (signal.equals("ANSWERED") || signal.equals("DISPUTED")) {
            var disputed = openDisputes(ws, told);
            for (var comment : comments)
                if (comment.account() != null
                        && disputed.contains(new Disputed(comment.findingVersion(), comment.account())))
                    matching.add(comment.findingVersion());
        }
        return explained.stream()
                .filter(answer -> matching.contains(answer.findingVersionId()))
                .limit(limit)
                .toList();
    }

    private static boolean matches(SentFeedback.Answer answer, String signal) {
        return signal.equals("ANSWERED")
                || (answer.resolution() != null && answer.resolution().name().equals(signal))
                || (answer.usefulness() != null && answer.usefulness().name().equals(signal));
    }

    private Set<Disputed> openDisputes(long ws, Set<UUID> findingVersions) {
        return jdbc.sql("""
                SELECT d.finding_version_id,d.created_by_id FROM reviews.dispute d
                WHERE d.workspace_id=:ws AND d.finding_version_id=ANY(:versions) AND d.decision IS NULL
                  AND d.created_by_id IS NOT NULL
                """)
                .param("ws", ws)
                .param("versions", findingVersions.toArray(UUID[]::new))
                .query((row, _) -> new Disputed(row.getObject(1, UUID.class), row.getLong(2)))
                .set();
    }
}
