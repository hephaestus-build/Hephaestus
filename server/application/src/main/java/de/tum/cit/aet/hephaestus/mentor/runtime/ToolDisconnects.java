package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.events.ContentFree;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Clock;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.node.JsonNodeFactory;

/** After a tool is disconnected, each Mentor of the workspace ends what its person wrote over that connection. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class ToolDisconnects {
    private final MentorRuntime runtime;
    private final SessionRecordRepository sessions;
    private final OwnerScope owners;
    private final TransactionTemplate transactions;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    /** What a person writes after {@code at}, over a later connection to the same tool, stays. */
    public record ForgetTool(
            UUID id, long workspaceId, @ContentFree String connection, Instant at) {}

    /** The transaction of the caller stores this work. {@code connection} is the one that the messages name. */
    public void forgetTool(long workspace, String connection) {
        events.publishEvent(new ForgetTool(UUID.randomUUID(), workspace, connection, clock.instant()));
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void forget(ForgetTool event) {
        var done = new HashSet<String>();
        ResponseStatusException open = null;
        // An account claim can move a history to another Mentor meanwhile, so the rows are read until none is new.
        for (var next = mentors(event, done); !next.isEmpty(); next = mentors(event, done)) {
            for (String address : next) {
                try {
                    forget(event, address);
                } catch (ResponseStatusException failure) {
                    // A busy Mentor does not hold up the others. The publication stays open for it.
                    open = failure;
                }
            }
            done.addAll(next);
        }
        if (open != null) throw open;
    }

    private List<String> mentors(ForgetTool event, Set<String> done) {
        return Objects.requireNonNull(transactions.execute(status -> {
                    owners.ofWorkspaceJob(event.workspaceId());
                    return sessions.findMentors(event.workspaceId());
                }))
                .stream()
                .filter(address -> !done.contains(address))
                .toList();
    }

    private void forget(ForgetTool event, String address) {
        String id = event.id().toString();
        var input = JsonNodeFactory.instance.objectNode().put("kind", "forget").put("connection", event.connection());
        try {
            MentorOperations.value(runtime.requireClient()
                    .post(
                            "event",
                            event.workspaceId(),
                            "session:" + address,
                            "system",
                            1,
                            "PERSONAL",
                            id,
                            MentorOperations.envelope(address, "event", id, id, event.at(), input)));
        } catch (ResponseStatusException failure) {
            // The session is erased.
            if (failure.getStatusCode() != HttpStatus.FORBIDDEN) throw failure;
        }
    }
}
