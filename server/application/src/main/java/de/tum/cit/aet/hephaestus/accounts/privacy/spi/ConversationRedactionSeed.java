package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * The conversation entries that a person-erasure step hands to the conversation redaction, by how the redaction follows
 * them. The step redacts exactly these, and the account export leaves out what their redaction will reach (#5668).
 *
 * @param withDerived entries redacted with the answers that may have copied them and what derives from those
 * @param withReaders entries redacted with the entries whose basis read them and what derives from those
 */
public record ConversationRedactionSeed(Set<UUID> withDerived, Set<UUID> withReaders) {
    public static final ConversationRedactionSeed NONE = new ConversationRedactionSeed(Set.of(), Set.of());

    public ConversationRedactionSeed {
        withDerived = Set.copyOf(withDerived);
        withReaders = Set.copyOf(withReaders);
    }

    public static ConversationRedactionSeed withDerived(Collection<UUID> entries) {
        return new ConversationRedactionSeed(Set.copyOf(entries), Set.of());
    }

    public boolean isEmpty() {
        return withDerived.isEmpty() && withReaders.isEmpty();
    }

    public ConversationRedactionSeed and(ConversationRedactionSeed other) {
        var derived = new LinkedHashSet<>(withDerived);
        derived.addAll(other.withDerived);
        var readers = new LinkedHashSet<>(withReaders);
        readers.addAll(other.withReaders);
        return new ConversationRedactionSeed(derived, readers);
    }
}
