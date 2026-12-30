package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.aimodels.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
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
public class CalibrationCleanup {
    private final OwnerScope owners;
    private final SavedCaseRepository cases;
    private final JdbcTemplate jdbc;
    private final RuntimeClient client;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate read;

    CalibrationCleanup(
            OwnerScope owners,
            SavedCaseRepository cases,
            JdbcTemplate jdbc,
            RuntimeClient client,
            ApplicationEventPublisher events,
            PlatformTransactionManager transactions) {
        this.owners = owners;
        this.cases = cases;
        this.jdbc = jdbc;
        this.client = client;
        this.events = events;
        read = new TransactionTemplate(transactions);
        read.setPropagationBehavior(Propagation.REQUIRES_NEW.value());
        read.setReadOnly(true);
    }

    public record Removed(long workspaceId, long accountId, UUID sessionId) {}

    private List<UUID> addresses(long ws, long account, boolean includeUnbound) {
        return Objects.requireNonNull(read.execute(status -> {
            owners.ofJob(account);
            return jdbc.queryForList("""
                SELECT id FROM calibration_session
                WHERE workspace_id=? AND account_id=? AND (? OR case_id IS NOT NULL)
                ORDER BY id
                """, UUID.class, ws, account, includeUnbound);
        }));
    }

    void capture(long ws, long account, UUID capture) {
        var ids = jdbc.queryForList("""
                SELECT id FROM calibration_session
                WHERE workspace_id=? AND account_id=? AND case_id=?
                ORDER BY id
                """, UUID.class, ws, account, capture);
        for (var id : ids) events.publishEvent(new Removed(ws, account, Objects.requireNonNull(id)));
    }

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
        body.putObject("owner").put("kind", "calibration").put("id", id.toString());
        var reply = client.post("control", ws, "calibration:" + id, principal, 1, "OPERATIONAL", id + "/" + op, body);
        if (!reply.path("ok").asBoolean(false)) throw new IllegalStateException("Calibration control failed.");
        return reply.required("value");
    }

    public JsonNode inputs(long ws, long account, UUID id) {
        return control(ws, id, "account:" + account, "export").required("inputs");
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void deliver(Removed command) {
        long ws = command.workspaceId();
        UUID id = command.sessionId();
        // A source purge can leave unrelated cases intact. A delayed or repeated event cannot erase a live session.
        if (Boolean.TRUE.equals(read.execute(status -> {
            owners.ofJob(command.accountId());
            return jdbc.queryForObject(
                    "SELECT EXISTS(SELECT 1 FROM calibration_session WHERE workspace_id=? AND account_id=? AND id=?)",
                    Boolean.class,
                    ws,
                    command.accountId(),
                    id);
        }))) return;
        var reply = control(ws, id, "system", "erase");
        if (!"canceled".equals(reply.path("state").asString("")))
            throw new IllegalStateException("Calibration erasure is unconfirmed.");
    }
}
