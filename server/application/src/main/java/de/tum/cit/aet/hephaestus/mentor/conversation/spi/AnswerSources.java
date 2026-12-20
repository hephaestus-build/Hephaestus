package de.tum.cit.aet.hephaestus.mentor.conversation.spi;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * What a personal answer read, as "What Hephaestus used" shows it (ADR 0157 decision 8). An answer's basis id is the
 * id of the attempt that wrote it, so the mentor, which records each attempt's basis, implements this port. Each read
 * rechecks every source.
 */
public interface AnswerSources {

    /**
     * The sources of each basis that the account's personal attempts recorded, in order of first use, each source once.
     * A basis that names no such attempt has none. It runs in the caller's transaction, which binds the account as its
     * owner, so a basis of another account reads as none.
     */
    Map<UUID, List<Source>> of(long accountId, Collection<UUID> basisIds);

    /**
     * One source and whether the person can still see it. {@code available} is false once the source is gone, and also
     * for a kind that has no recheck yet, so the receipt never claims a source that it did not check.
     */
    record Source(AnswerSourceKind kind, boolean available) {}
}
