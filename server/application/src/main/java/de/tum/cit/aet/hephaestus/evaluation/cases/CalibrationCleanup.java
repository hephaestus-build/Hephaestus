package de.tum.cit.aet.hephaestus.evaluation.cases;

import de.tum.cit.aet.hephaestus.context.evidence.CaseEvidence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.reviews.runs.CalibrationPurge;
import de.tum.cit.aet.hephaestus.reviews.runs.CalibrationSessions;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;

/** Resolve addresses under each account's policy, then publish in the transaction that removes the rows. */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@OwnerScope.StoredOwnerOperation
public class CalibrationCleanup implements CalibrationPurge {
    private final OwnerScope owners;
    private final SavedCaseRepository cases;
    private final CalibrationSessions sessions;
    private final RuntimeClient client;
    private final CaseEvidence.Removal evidence;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate read;

    CalibrationCleanup(
            OwnerScope owners,
            SavedCaseRepository cases,
            CalibrationSessions sessions,
            RuntimeClient client,
            CaseEvidence.Removal evidence,
            ApplicationEventPublisher events,
            PlatformTransactionManager transactions) {
        this.owners = owners;
        this.cases = cases;
        this.sessions = sessions;
        this.client = client;
        this.evidence = evidence;
        this.events = events;
        read = new TransactionTemplate(transactions);
        read.setPropagationBehavior(Propagation.REQUIRES_NEW.value());
        read.setReadOnly(true);
    }

    public record Removed(long workspaceId, long accountId, UUID conversationId) {}

    public record CaseRemoved(long workspaceId, UUID caseId, long itemId) {}

    private List<UUID> addresses(long ws, long account, boolean includeUnbound) {
        return Objects.requireNonNull(read.execute(status -> {
            owners.ofJob(account);
            return sessions.findConversationIds(ws, account, includeUnbound);
        }));
    }

    void deleting(long ws, long account, UUID savedCase) {
        for (var id : sessions.findConversationIdsOfCase(ws, account, savedCase))
            events.publishEvent(new Removed(ws, account, id));
        cases.findCase(ws, account, savedCase)
                .ifPresent(row -> events.publishEvent(new CaseRemoved(ws, savedCase, row.itemId())));
    }

    /** The copy belongs to the workspace, and the transaction that deletes the case belongs to a person. */
    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void remove(CaseRemoved command) {
        evidence.removeCase(command.workspaceId(), command.caseId(), command.itemId());
    }

    @Override
    public void workspace(long ws, boolean includeUnbound) {
        for (var owner : cases.findOwners()) {
            if (owner.workspaceId() == ws) collect(ws, owner.accountId(), includeUnbound);
        }
    }

    public void account(long account) {
        for (var owner : cases.findOwners()) {
            if (owner.accountId() == account) collect(owner.workspaceId(), account, true);
        }
    }

    private void collect(long ws, long account, boolean includeUnbound) {
        for (var id : addresses(ws, account, includeUnbound)) events.publishEvent(new Removed(ws, account, id));
    }

    private JsonNode control(long ws, UUID id, String principal, String op) {
        var body = JsonNodeFactory.instance.objectNode().put("generation", 1).put("op", op);
        body.putObject("owner").put("kind", "case").put("id", id.toString());
        var reply = client.post("control", ws, "calibration:" + id, principal, id + "/" + op, body);
        if (!reply.path("ok").asBoolean(false)) throw new IllegalStateException("Calibration control failed.");
        return reply.required("value");
    }

    public JsonNode inputs(long ws, long account, UUID id) {
        return control(ws, id, "account:" + account, "export").required("inputs");
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void deliver(Removed command) {
        long ws = command.workspaceId();
        UUID id = command.conversationId();
        // A source purge can leave unrelated cases intact. A delayed or repeated event cannot erase a live
        // conversation.
        if (Boolean.TRUE.equals(read.execute(status -> {
            owners.ofJob(command.accountId());
            return sessions.existsSession(ws, command.accountId(), id);
        }))) return;
        var reply = control(ws, id, "system", "erase");
        if (!"canceled".equals(reply.path("state").asString("")))
            throw new IllegalStateException("Calibration erasure is unconfirmed.");
    }
}
