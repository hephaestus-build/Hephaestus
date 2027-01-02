package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import de.tum.cit.aet.hephaestus.platform.persistence.events.ContentFree;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * A subject of {@code session_person} is erased, or it became another person. Publish one event for each session that
 * has a row about the subject, in the transaction that changes the row. The runtime hears of it after the commit, again
 * until it has confirmed, so the row need not wait.
 *
 * @param id names this change. The runtime takes a repeated delivery once.
 * @param session {@code personal:<workspace>/<account>} or {@code shared:<item>}
 * @param subject the account id of a person, or {@code tool:<id>} ({@link People})
 * @param now the person that the subject is from now on, or null when the session must erase what it holds
 */
public record SessionSubject(
        UUID id,
        long workspaceId,
        @ContentFree String session,
        @ContentFree String subject,
        @ContentFree @Nullable String now) {
    public static SessionSubject erased(long workspaceId, String session, String subject) {
        return new SessionSubject(UUID.randomUUID(), workspaceId, session, subject, null);
    }

    /** Somebody took over this tool account or unclaimed account. */
    public static SessionSubject claimed(long workspaceId, String session, String subject, String now) {
        return new SessionSubject(UUID.randomUUID(), workspaceId, session, subject, now);
    }
}
