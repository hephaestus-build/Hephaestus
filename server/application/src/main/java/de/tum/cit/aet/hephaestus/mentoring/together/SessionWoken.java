package de.tum.cit.aet.hephaestus.mentoring.together;

import de.tum.cit.aet.hephaestus.platform.events.ContentFree;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

/**
 * Something waits in the inbox of a session. Publish it in the transaction that writes what waits. The runtime hears of
 * it after the commit, again until it has confirmed. A wake says only that there is something: the session reads its
 * inbox itself, so two wakes before it has read cost one turn.
 *
 * @param id names this wake. The runtime takes a repeated delivery once.
 * @param session {@code personal:<workspace>/<account>} or {@code shared:<item>}
 */
public record SessionWoken(
        UUID id,
        long workspaceId,
        @ContentFree String session,
        @ContentFree String cause,
        Instant at,
        boolean routed) {
    public static SessionWoken from(long workspace, String session, String cause, Instant at, boolean routed) {
        String delivery = workspace + "/" + session + "/" + cause;
        return new SessionWoken(
                UUID.nameUUIDFromBytes(delivery.getBytes(StandardCharsets.UTF_8)),
                workspace,
                session,
                cause,
                at,
                routed);
    }

    public SessionWoken(long workspaceId, String session) {
        this(UUID.randomUUID(), workspaceId, session, "wake", Instant.now(), false);
    }
}
