package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Redacts the Hephaestus answers that may show feedback about an erased person, in the caller's transaction. The
 * erasure of a feedback copy calls it before the copy, and with it the link to the answer, goes.
 */
public interface PersonFeedbackAnswerRedaction {
    /**
     * Every answer of the claimed turns that still holds words, and the bound answers, to redact with the answers that
     * derive from them. A turn that claimed the feedback can show its words in any of its answers, whatever its receipt
     * says. A person erasure's export read names the same answers before the step runs (#5668).
     *
     * @param claimedTurns the turns that claimed a copy, by the workspace of the copy
     * @param boundAnswers the answers that a receipt bound to a copy
     * @param ownerAccountId only the answers in this account's conversations, or all of them when {@code null}
     */
    ConversationRedactionSeed claimedAnswers(
            Map<Long, ? extends Collection<UUID>> claimedTurns,
            Collection<UUID> boundAnswers,
            @Nullable Long ownerAccountId);

    /** Redacts the seed's answers and every copy of them, with what derives from them. */
    void redact(ConversationRedactionSeed seed);
}
