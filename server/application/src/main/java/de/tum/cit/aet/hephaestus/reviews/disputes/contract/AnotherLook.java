package de.tum.cit.aet.hephaestus.reviews.disputes.contract;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import java.time.Instant;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;

/**
 * The review of a work item that its own session asks for, with one question that the checks do not answer. The caller
 * proves that the session is the one of the item.
 */
public interface AnotherLook {
    /**
     * Runs with no transaction: the pins and source reads fetch from the provider.
     *
     * @param stands whether no erasure ended the question since the session asked it. It runs in the transaction that
     *     stores the review, and holds its answer until the end of that transaction
     */
    Answer request(Look look, BooleanSupplier stands);

    /**
     * Erases each question that a session of the workspace asked in this time. Nobody can say whose words a question
     * repeats, so it erases them all. An open review with such a question ends, and what its run kept goes too. The
     * checks stay. Runs in a transaction of its own.
     */
    void eraseQuestions(long workspaceId, Instant from, Instant to);

    /** A question about a recorded Review pins all its inputs. A webhook can name only the provider version. */
    sealed interface Revision {
        record Reviewed(ItemVersion version) implements Revision {}

        record Observed(ProviderVersion version) implements Revision {}
    }

    /**
     * @param session the address of the session, which the review names as its cause
     * @param key names this call, so that a repeat of it finds its review
     * @param revision the revision that the question is about, or null for the current one
     * @param root the first cause of the turn that asks
     */
    record Look(
            long workspace,
            long item,
            String session,
            String key,
            @Nullable Revision revision,
            String question,
            String root) {}

    sealed interface Answer {
        record Asked(UUID review) implements Answer {}

        /** @param reason what the session reads instead of a review */
        record Refused(String reason) implements Answer {}
    }
}
