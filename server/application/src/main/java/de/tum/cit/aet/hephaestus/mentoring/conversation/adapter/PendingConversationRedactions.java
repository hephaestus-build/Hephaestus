package de.tum.cit.aet.hephaestus.mentoring.conversation.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PendingAnswerRedactions;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationEntryRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.mentoring.conversation.spi.ActiveErasureConversationSeeds;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the remaining steps of the active person erasures will redact among an account's entries: their seeds, followed
 * as {@link ConversationRedaction} follows them, by the same statement ({@link ConversationEntryRepository#REDACTION_TARGETS})
 * and in the same batches (#5668). A step that commits between this read and the export's own read redacts the entry,
 * and its trigger expires the export under the owner's export fence, so the export never serves it.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PendingConversationRedactions implements PendingAnswerRedactions {
    private final ConversationEntryRepository entries;
    private final ActiveErasureConversationSeeds seeds;

    // Joins the caller's transaction: the account export reads it under its source fence.
    @Override
    @Transactional(readOnly = true)
    public Set<UUID> pendingAmong(long accountId, Collection<UUID> entryIds) {
        if (entryIds.isEmpty()) return Set.of();
        var seed = seeds.pendingConversationRedaction(accountId);
        if (seed.isEmpty()) return Set.of();
        UUID[] among = entryIds.stream().distinct().toArray(UUID[]::new);
        var pending = new HashSet<UUID>();
        pending.addAll(reached(seed.withDerived(), true, among));
        pending.addAll(reached(seed.withReaders(), false, among));
        return Set.copyOf(pending);
    }

    /** {@code redactWithDerived} with copied answers, {@code redactWithReaders} without. */
    private Set<UUID> reached(Set<UUID> seed, boolean withCopiedAnswers, UUID[] among) {
        if (seed.isEmpty()) return Set.of();
        UUID[] ids = seed.toArray(UUID[]::new);
        Set<UUID> holdingWords = new HashSet<>(entries.unredactedAmong(ids));
        var reached = new HashSet<UUID>();
        for (int from = 0; from < ids.length; from += ConversationRedaction.REDACTION_BATCH) {
            UUID[] batch =
                    Arrays.copyOfRange(ids, from, Math.min(ids.length, from + ConversationRedaction.REDACTION_BATCH));
            reached.addAll(entries.findRedactionTargets(
                    batch,
                    Arrays.stream(batch).filter(holdingWords::contains).toArray(UUID[]::new),
                    true,
                    withCopiedAnswers,
                    true,
                    among));
        }
        return reached;
    }
}
