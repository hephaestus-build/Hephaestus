package de.tum.cit.aet.hephaestus.mentoring.conversation.spi;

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
     * The sources of each basis that the account's personal attempts recorded, in order of first use, each source once,
     * with the goal that a turn of the workspace's conversation read. A basis that names neither has none. The caller
     * passes only bases of the account's own conversation. It runs in the caller's transaction, which binds the account
     * as its owner, so a personal attempt of another account reads as none.
     */
    Map<UUID, List<Source>> of(long workspaceId, long accountId, Collection<UUID> basisIds);

    /**
     * One source and whether the person can still see it. {@code available} is false once the source is gone, and also
     * for a kind that has no recheck yet, so the receipt never claims a source that it did not check.
     */
    record Source(AnswerSourceKind kind, boolean available) {}
}
