package de.tum.cit.aet.hephaestus.mentoring.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.ai.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.mentoring.together.SessionDeliveries;
import de.tum.cit.aet.hephaestus.mentoring.together.SessionWoken;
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

/** Wakes a session after something was written for it. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class SessionWakes {
    private final RuntimeClient runtime;
    private final PersonalSessionAbsorption absorption;
    private final Members members;
    private final WorkspaceLocks workspaces;
    private final Removals removals;
    private final SessionRecordRepository sessions;
    private final OwnerScope owners;
    private final TransactionTemplate transactions;
    private final Clock clock;
    private final SessionDeliveries deliveries;

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void wake(SessionWoken woken) {
        long workspace = woken.workspaceId();
        String session = woken.session();
        var person = person(workspace, session);
        var input = transactions.execute(status -> {
            // An erasure or a purge that starts now waits, so it finds the row of a store that this wake makes.
            if (person == null ? !workspaces.holdActive(workspace) : !admits(workspace, person)) return null;
            owners.ofWorkspaceJob(workspace);
            var body = deliveries.load(woken);
            if (body.isEmpty()) return null;
            sessions.record(session, workspace, person, clock.instant());
            return body.orElseThrow();
        });
        // The workspace is closed, or the person left it. A later wake finds what still waits.
        if (input == null) return;
        String id = woken.id().toString();
        try {
            PersonalSessionOperations.value(runtime.post(
                    "event",
                    workspace,
                    "session:" + session,
                    "system",
                    id,
                    PersonalSessionOperations.envelope(session, "event", id, woken.cause(), woken.at(), input)));
        } catch (ResponseStatusException failure) {
            // The session is erased, so nobody waits for this.
            if (failure.getStatusCode().value() != 403) throw failure;
        }
    }

    private boolean admits(long workspace, long person) {
        if (!removals.holdForAccount(person, Removals.AccountWrite.CONTENT)) return false;
        return switch (members.tryHold(workspace, person)) {
            case ACTIVE -> {
                // While the conversations of an account move, neither of its personal sessions takes news.
                absorption.check(workspace, person);
                yield true;
            }
            case INACTIVE -> false;
            case BUSY -> throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        };
    }

    private static @Nullable Long person(long workspace, String session) {
        String personal = "personal:" + workspace + "/";
        if (session.startsWith(personal)) return Long.valueOf(session.substring(personal.length()));
        if (session.startsWith("shared:")) return null;
        throw new IllegalArgumentException("Not a session of this workspace");
    }
}
