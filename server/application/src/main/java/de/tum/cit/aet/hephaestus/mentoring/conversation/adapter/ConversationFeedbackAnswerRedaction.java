package de.tum.cit.aet.hephaestus.mentoring.conversation.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationRedactionSeed;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonFeedbackAnswerRedaction;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** The answers of a turn that claimed feedback about an erased person go, with what derives from them (#5150). */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ConversationFeedbackAnswerRedaction implements PersonFeedbackAnswerRedaction {
    private final ConversationEntryRepository entries;
    private final ConversationRedaction redaction;

    @Override
    public ConversationRedactionSeed claimedAnswers(
            Map<Long, ? extends Collection<UUID>> claimedTurns,
            Collection<UUID> boundAnswers,
            @Nullable Long ownerAccountId) {
        var answers = new LinkedHashSet<UUID>(
                ownerAccountId == null || boundAnswers.isEmpty()
                        ? boundAnswers
                        : entries.ownedAmong(boundAnswers.toArray(UUID[]::new), ownerAccountId));
        claimedTurns.forEach((workspace, turns) -> {
            if (!turns.isEmpty()) answers.addAll(entries.findUnredactedAnswerIds(workspace, turns, ownerAccountId));
        });
        return ConversationRedactionSeed.withDerived(answers);
    }

    @Override
    public void redact(ConversationRedactionSeed seed) {
        // Locks the conversation trees before the caller deletes the copies, as a receipt takes them.
        redaction.redactWithDerived(seed.withDerived());
        redaction.redactWithReaders(seed.withReaders());
    }
}
