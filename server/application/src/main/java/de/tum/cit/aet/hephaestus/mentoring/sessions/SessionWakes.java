package de.tum.cit.aet.hephaestus.mentoring.sessions;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.QuestionMeters;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLog;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLogEvent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLogField;
import de.tum.cit.aet.hephaestus.mentoring.conversations.telemetry.MentoringLogKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionDeliveries;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.SessionWoken;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.reviews.disputes.contract.AnotherLook;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** Wakes a session after something was written for it. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class SessionWakes {
    private static final MentoringLog LOG = MentoringLog.of(SessionWakes.class);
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
    private final AnotherLook reviews;
    private final QuestionMeters meters;

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void wake(SessionWoken woken) {
        OrganizationJobs.workspace(woken.workspaceId()).run(() -> deliver(woken));
    }

    private void deliver(SessionWoken woken) {
        long workspace = woken.workspaceId();
        String session = woken.session();
        var person = person(workspace, session);
        var input = transactions.execute(status -> {
            // An erasure or a purge that starts now waits, so it finds the row of a store that this wake makes.
            if (person == null ? !workspaces.holdActive(workspace) : !admits(workspace, person)) {
                end(woken, QuestionMeters.Outcome.STOPPED);
                return null;
            }
            owners.ofWorkspaceJob(workspace);
            var body = deliveries.load(woken);
            if (body.isEmpty()) return null;
            // A note only ends copies. A place where Hephaestus never talked has none.
            if (body.orElseThrow().path("effect").asString("").equals("NOTE")
                    && !sessions.existsByWorkspaceIdAndAddress(workspace, session)) return null;
            sessions.record(session, workspace, person, clock.instant());
            return body.orElseThrow();
        });
        // The workspace is closed, or the person left it. A later wake finds what still waits, except a question.
        if (input == null) return;
        if (input.path("effect").asString("").equals("RECHECK")) {
            if (recheck(woken, input)) return;
            input.put("effect", "TURN");
        }
        send(woken, session, input);
        var item = woken.item();
        // The session that writes on the item can have read the deleted message too.
        if (item == null
                || session.equals(Sessions.shared(item))
                || !input.path("removed").asBoolean(false)
                || !Boolean.TRUE.equals(transactions.execute(status -> {
                    owners.ofWorkspaceJob(workspace);
                    return sessions.existsByWorkspaceIdAndAddress(workspace, Sessions.shared(item));
                }))) return;
        send(woken, Sessions.shared(item), input.put("effect", "NOTE"));
    }

    /** Ends the question of this wake, if it has one. Nothing brings it again. */
    private void end(SessionWoken woken, QuestionMeters.Outcome outcome) {
        var item = woken.item();
        if (item == null) return;
        owners.ofWorkspaceJob(woken.workspaceId());
        deliveries
                .load(woken)
                .filter(input -> input.has("message")
                        && !input.path("effect").asString("").equals("NOTE"))
                .filter(_ -> deliveries.decided(woken.workspaceId(), item, woken.id(), clock.instant()))
                .ifPresent(_ -> meters.ended(outcome, null));
    }

    private void send(SessionWoken woken, String session, ObjectNode input) {
        String id = woken.id().toString();
        var response = runtime.post(
                "event",
                woken.workspaceId(),
                "session:" + session,
                "system",
                id,
                PersonalSessionOperations.envelope(session, "event", id, woken.cause(), woken.at(), input));
        // The session is erased, so nobody waits for this. Any other refusal is our own fault, and the wake repeats.
        if (response.path("reason").asString("").equals("gone"))
            transactions.executeWithoutResult(status -> end(woken, QuestionMeters.Outcome.WITHDRAWN));
        else PersonalSessionOperations.value(response);
    }

    private boolean recheck(SessionWoken wake, JsonNode input) {
        var item = wake.item();
        var findings = input.path("findings");
        if (item == null || findings.size() != 1)
            throw new IllegalStateException("An objection must identify one Finding on this item");
        var finding = findings.path(0);
        // Keep references only. The Review reads the reply from the work under its own access check.
        String question = "Read reply %s in thread %s. Does it change Finding %s from Check %s on version %s?"
                .formatted(
                        input.path("message").asString(),
                        input.path("thread").asString(),
                        finding.path("finding").asString(),
                        finding.path("check").asString(),
                        finding.path("version").asString());
        var look = new AnotherLook.Look(
                wake.workspaceId(),
                item,
                Sessions.shared(item),
                wake.id().toString(),
                new AnotherLook.Revision.Observed(
                        new ProviderVersion(input.path("version").asString())),
                question,
                wake.cause());
        try {
            var answer = reviews.request(look, () -> deliveries.holdsObjection(wake, item));
            // The session can still tell the author that it cannot check the point.
            if (answer instanceof AnotherLook.Answer.Refused) return false;
        } catch (RuntimeException failure) {
            // The item or the question can disappear after load. Do not send that question to the runtime.
            if (!(failure instanceof SecurityException
                    || failure instanceof EntityNotFoundException
                    || failure instanceof InvalidInputException)) {
                throw new IllegalStateException("Could not request the review for wake " + wake.id(), failure);
            }
            LOG.info(
                    MentoringLogEvent.RECHECK_STOPPED,
                    failure,
                    MentoringLogField.of(MentoringLogKey.WORKSPACE_ID, wake.workspaceId()));
        }
        transactions.executeWithoutResult(status -> {
            owners.ofWorkspaceJob(wake.workspaceId());
            if (deliveries.decided(wake.workspaceId(), item, wake.id(), clock.instant()))
                meters.ended(QuestionMeters.Outcome.REVIEW, null);
        });
        return true;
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
