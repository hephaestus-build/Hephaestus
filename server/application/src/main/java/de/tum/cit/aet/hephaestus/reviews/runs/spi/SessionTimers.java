package de.tum.cit.aet.hephaestus.reviews.runs.spi;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;
import org.jspecify.annotations.Nullable;

/** The caller owns the instruction. A timer can wake it once, by observation or by time. */
public interface SessionTimers {
    record Wake(long workspaceId, long item, @Nullable Long account, UUID instruction, String reason) {}

    UUID agree(
            long workspaceId,
            long connection,
            long item,
            @Nullable Long person,
            UUID instruction,
            String cause,
            Instant due,
            @Nullable String event);

    List<UUID> matching(long workspaceId, long connection, long item, String event);

    List<Long> workspaces(Instant now);

    List<UUID> due(long workspaceId, Instant now);

    void observe(
            long workspaceId,
            UUID id,
            long connection,
            long item,
            String cause,
            String event,
            Instant at,
            Instant now,
            Predicate<Wake> deliver);

    void timeout(long workspaceId, UUID id, Instant now, Predicate<Wake> deliver);

    /** A timer whose owner stores the ID and acts on expiry. */
    record Deadline(UUID id, Instant due, String cause) {}

    UUID schedule(long workspaceId, String cause, Instant due);

    void move(long workspaceId, UUID id, String cause, Instant due);

    Optional<Deadline> deadline(long workspaceId, UUID id);

    List<Deadline> elapsed(long workspaceId, Instant now);

    boolean cancel(long workspaceId, UUID id, @Nullable Instant dueBy);
}
