package de.tum.cit.aet.hephaestus.mentor.conversation;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamMessageKind;
import de.tum.cit.aet.hephaestus.mentor.conversation.spi.TeamQuestions;
import de.tum.cit.aet.hephaestus.workspaces.integration.core.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.ProjectTeams;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The discussion's side of a team question's answer: the reads that {@link TeamQuestions} names. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class TeamQuestionReads implements TeamQuestions {
    private final TeamDiscussionRepository discussions;
    private final ContentAudienceGuard guard;
    private final ProjectTeams teams;

    @Override
    public Optional<Question> find(long workspaceId, UUID teamId, UUID messageId) {
        return discussions
                .findQuestion(workspaceId, teamId, messageId)
                .map(row -> new Question(
                        row.reviewId(),
                        row.threadId(),
                        row.id(),
                        row.seq(),
                        row.authorAccountId(),
                        row.body(),
                        row.createdAt()));
    }

    @Override
    public List<Earlier> before(long workspaceId, UUID teamId, UUID threadId, long seq, int limit) {
        if (limit <= 0) return List.of();
        return discussions.findBefore(workspaceId, teamId, threadId, seq, limit).stream()
                .map(row -> new Earlier(
                        row.id(),
                        row.seq(),
                        TeamMessageKind.MEMBER.name().equals(row.kind()),
                        row.body(),
                        row.createdAt()))
                .toList();
    }

    /**
     * Asks the content audience guard for each current member, so a result counts only when the whole team reads it. A
     * member who may not read the review leaves nothing.
     */
    @Override
    public Set<UUID> readableByTheTeam(long workspaceId, UUID teamId, UUID reviewId, Collection<UUID> resultIds) {
        var members = teams.currentMemberAccounts(workspaceId, teamId);
        if (members.isEmpty() || resultIds.isEmpty()) return Set.of();
        Set<UUID> readable = new HashSet<>(resultIds);
        for (long member : members) {
            if (!guard.mayReadReview(workspaceId, reviewId, member)) return Set.of();
            readable.retainAll(guard.readableObservations(workspaceId, readable, member));
            if (readable.isEmpty()) return Set.of();
        }
        return Set.copyOf(readable);
    }
}
