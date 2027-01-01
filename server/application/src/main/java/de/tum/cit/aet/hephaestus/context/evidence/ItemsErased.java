package de.tum.cit.aet.hephaestus.context.evidence;

import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * These items are gone. It is published in the transaction that erases them. A reader that kept their words outside the
 * database has to end them.
 *
 * @param since when the first of them was stored, so no earlier word can repeat them
 * @param to the end of this time when a restore repeats the erasure, or null for an erasure of now
 */
public record ItemsErased(
        UUID id,
        long workspaceId,
        Set<Long> items,
        Instant since,
        @Nullable Instant to) {}
