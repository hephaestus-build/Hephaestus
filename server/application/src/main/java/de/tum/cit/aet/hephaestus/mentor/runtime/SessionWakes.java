package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.mentor.together.SessionWoken;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import java.time.Clock;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.node.JsonNodeFactory;

/** Wakes a session after something was written for it. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class SessionWakes {
    private final RuntimeClient runtime;
    private final MentorAbsorption absorption;
    private final Members members;
    private final WorkspaceLocks workspaces;
    private final Removals removals;
    private final SessionRecordRepository sessions;
    private final OwnerScope owners;
    private final TransactionTemplate transactions;
    private final Clock clock;

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void wake(SessionWoken woken) {
        long workspace = woken.workspaceId();
        String session = woken.session();
        var person = person(workspace, session);
        boolean there = Boolean.TRUE.equals(transactions.execute(status -> {
            // An erasure or a purge that starts now waits, so it finds the row of a store that this wake makes.
            if (person == null ? !workspaces.holdActive(workspace) : !admits(workspace, person)) return false;
            owners.ofWorkspaceJob(workspace);
            sessions.record(session, workspace, person, clock.instant());
            return true;
        }));
        // The workspace is closed, or the person left it. A later wake finds what still waits.
        if (!there) return;
        String id = woken.id().toString();
        var input = JsonNodeFactory.instance.objectNode().put("kind", "wake");
        try {
            MentorOperations.value(runtime.post(
                    "event",
                    workspace,
                    "session:" + session,
                    "system",
                    1,
                    person == null ? "OPERATIONAL" : "PERSONAL",
                    id,
                    MentorOperations.envelope(session, "event", id, id, clock.instant(), input)));
        } catch (ResponseStatusException failure) {
            // The session is erased, so nobody waits for this.
            if (failure.getStatusCode().value() != 403) throw failure;
        }
    }

    private boolean admits(long workspace, long person) {
        if (!removals.holdForAccount(person, Removals.AccountWrite.CONTENT)) return false;
        return switch (members.tryHold(workspace, person)) {
            case ACTIVE -> {
                // While the conversations of an account move, neither of its Mentors takes news.
                absorption.check(workspace, person);
                yield true;
            }
            case INACTIVE -> false;
            case BUSY -> throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        };
    }

    private static @Nullable Long person(long workspace, String session) {
        String mentor = "mentor:" + workspace + "/";
        if (session.startsWith(mentor)) return Long.valueOf(session.substring(mentor.length()));
        if (session.startsWith("work:")) return null;
        throw new IllegalArgumentException("Not a session of this workspace");
    }
}
