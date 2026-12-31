package de.tum.cit.aet.hephaestus.mentoring.adapter;

import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentoring.conversation.spi.AnswerSourceKind;
import de.tum.cit.aet.hephaestus.mentoring.conversation.spi.AnswerSources;
import de.tum.cit.aet.hephaestus.mentoring.memory.PersonalGoals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Reads the conversation's goal sources and checks whether each goal is still kept. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorAnswerSources implements AnswerSources {
    private final PersonalGoals goals;
    private final ConversationBasis conversationBasis;

    @Override
    @Transactional(propagation = Propagation.MANDATORY, readOnly = true)
    public Map<UUID, List<Source>> of(long workspaceId, long accountId, Collection<UUID> basisIds) {
        if (basisIds.isEmpty()) return Map.of();
        var read = conversationBasis.goalsOf(workspaceId, basisIds);
        if (read.isEmpty()) return Map.of();

        var kept = goals.keptGoalId(accountId);
        Map<UUID, List<Source>> sources = new HashMap<>();
        read.forEach((basis, goal) -> sources.put(
                basis, List.of(new Source(AnswerSourceKind.GOAL, kept != null && goal.equals(kept.toString())))));
        return sources;
    }
}
