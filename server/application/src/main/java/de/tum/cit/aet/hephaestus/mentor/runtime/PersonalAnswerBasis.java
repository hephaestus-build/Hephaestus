package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.spi.KeptGoals;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisKind;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisRef;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEvidenceBasis;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderObservation;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Whether what an answer outside a workspace rests on still stands: the goal that it read is kept, and no message that it
 * read was deleted. So an answer that read a deleted message or a forgotten goal is never stored. The
 * basis of such an answer is the attempt's own basis row. It denies every Slack answer, whose basis no reader proves yet.
 *
 * <p>The commit holds the account's owner row, which a delete of a message takes first, and this check takes the goal's
 * lock, which a Forget takes. An edit keeps the goal, so it ends no answer.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonalAnswerBasis implements MentorEvidenceBasis {
    private final MentorAttemptBasisEdgeRepository edges;
    private final MentorAppQuestionRepository questions;
    private final KeptGoals goals;

    @Override
    public boolean isCurrent(BasisRef basis, Audience audience, ScopeStamp scope, ProviderObservation observed) {
        return false;
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isCurrentForAttempt(
            BasisRef basis, Audience audience, ScopeStamp scope, UUID attemptId, long leaseEpoch) {
        if (audience.transport() != Transport.APP || !basis.id().equals(attemptId)) return false;
        long account = scope.accountId();
        Set<UUID> messages = new HashSet<>();
        Set<String> readGoals = new HashSet<>();
        for (var edge : edges.personalEdges(account, List.of(attemptId))) {
            switch (BasisKind.valueOf(edge.getKind())) {
                case MESSAGE -> messages.add(UUID.fromString(edge.getRefId()));
                case GOAL -> readGoals.add(edge.getRefId());
                default -> {
                    return false;
                }
            }
        }
        // The question is always read, so an attempt without a message recorded no basis.
        if (messages.isEmpty() || questions.existing(account, messages) != messages.size()) return false;
        if (readGoals.isEmpty()) return true;
        @Nullable UUID kept = goals.lockCurrentGoal(account);
        return kept != null && readGoals.equals(Set.of(kept.toString()));
    }
}
