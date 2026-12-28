package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionWebhookRepository.HookRow;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Hook;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet.Target;
import de.tum.cit.aet.hephaestus.connections.rules.Upkeep.Waiting;
import de.tum.cit.aet.hephaestus.mentor.spi.Proof;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Stores the provider webhooks of each connection. Each read and write binds the connection's workspace, so one
 * transaction uses the webhooks of one workspace. {@link #holders} finds a webhook by its provider id in all of them.
 */
@Component
@RequiredArgsConstructor
@OwnerScope.StoredOwnerOperation
public class ConnectionWebhooks implements WebhookDeliveryAuthority {
    private final ConnectionWebhookRepository rows;
    private final ConnectionRepository connections;
    private final OwnerScope owners;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    /** A connection that stores the webhook with a given provider id. */
    public record Holder(
            long workspaceId,
            long connectionId,
            Hook hook,
            @Nullable String route) {}

    @Transactional(readOnly = true)
    public boolean hasWebhook(long workspaceId, long connectionId) {
        return !read(workspaceId, connectionId).hooks().isEmpty();
    }

    /** Reads the rows, not an entity, so it is current after the caller took the lifecycle lock. */
    @Transactional(readOnly = true)
    public WebhookSet find(long workspaceId, long connectionId) {
        return read(workspaceId, connectionId);
    }

    private WebhookSet read(long workspaceId, long connectionId) {
        owners.ofWorkspaceJob(workspaceId);
        List<HookRow> found = rows.findHooks(workspaceId, connectionId);
        if (found.isEmpty()) return WebhookSet.NONE;
        HookRow first = found.getFirst();
        return new WebhookSet(
                first.registration(),
                first.target(),
                first.route(),
                found.stream()
                        .map(row -> new Hook(row.id(), row.projectId(), row.nativeId(), row.ownershipHash()))
                        .toList());
    }

    /** {@link #find} for a connection whose kind can hold webhooks. Another kind binds no workspace. */
    @Transactional(readOnly = true)
    public WebhookSet of(Connection connection) {
        return connection.getConfig().holdsHooks()
                ? read(connection.toRef().workspaceId(), connection.getId())
                : WebhookSet.NONE;
    }

    /**
     * Whether the connection holds this webhook now, in this registration and on this project. The caller holds the
     * lifecycle lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean admits(long workspaceId, long connectionId, UUID registration, UUID hook, @Nullable Long projectId) {
        owners.ofWorkspaceJob(workspaceId);
        return rows.findHook(workspaceId, connectionId, registration, hook).stream()
                .anyMatch(row -> Objects.equals(row.projectId(), projectId));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean holds(long workspaceId, long connectionId, Proof proof) {
        // The registration can be replaced since the receipt. Each disconnect and reconnect changes the lifecycle.
        return connections.existsByIdAndWorkspaceIdAndStateAndLifecycleGeneration(
                connectionId, workspaceId, ConnectionState.ACTIVE, proof.lifecycleGeneration());
    }

    /**
     * Stores {@code next} in place of {@code current}, which the caller read under the lifecycle lock. It also changes
     * the version of {@code owner}, so a registration that read the earlier webhooks cannot be adopted.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void replace(Connection owner, WebhookSet current, WebhookSet next) {
        if (current.equals(next)) return;
        EntityManager entities = Objects.requireNonNull(entityManager);
        long workspaceId = owner.toRef().workspaceId();
        owners.ofWorkspaceJob(workspaceId);
        UUID registration = next.registration();
        Target target = next.target();
        boolean sameRegistration = Objects.equals(current.registration(), registration);
        if (!sameRegistration && current.registration() != null) {
            rows.deleteRegistration(workspaceId, owner.getId());
        }
        if (registration != null && target != null) {
            if (sameRegistration) {
                var dropped = current.hooks().stream()
                        .filter(hook -> !next.hooks().contains(hook))
                        .map(Hook::id)
                        .toList();
                if (!dropped.isEmpty()) rows.deleteHooks(workspaceId, dropped);
            } else {
                entities.persist(new ConnectionWebhookRegistration(
                        registration, workspaceId, owner.getId(), target, next.route()));
                // The webhooks name the registration by a plain id, so Hibernate does not order the inserts.
                entities.flush();
            }
            for (Hook hook : next.hooks()) {
                if (!sameRegistration || !current.hooks().contains(hook)) {
                    entities.persist(new ConnectionWebhook(registration, workspaceId, target, hook));
                }
            }
        }
        entities.lock(owner, LockModeType.OPTIMISTIC_FORCE_INCREMENT);
    }

    /**
     * Stores when to ask about the webhooks again. A restart and another server then go on with the same wait. A
     * connection that ended since {@code read}, or that started again, keeps none.
     */
    @Transactional
    public void storeWait(Connection read, Waiting wait) {
        connections.storeWebhookWait(
                read.getId(),
                read.toRef().workspaceId(),
                read.getLifecycleGeneration(),
                wait,
                wait.about().projects().toArray(Long[]::new));
    }

    /** Each webhook is confirmed, or the connection starts or ends. */
    @Transactional
    public void endWait(long workspaceId, long connectionId) {
        connections.endWebhookWait(connectionId, workspaceId);
    }

    /** The connections in any state and workspace that store the webhook with this provider id. */
    @Transactional(readOnly = true)
    public List<Holder> holders(Target target, String nativeId) {
        return rows.findHolders(target.name(), nativeId).stream()
                .map(row -> new Holder(
                        row.getWorkspaceId(),
                        row.getConnectionId(),
                        new Hook(row.getHookId(), row.getProjectId(), nativeId, null),
                        row.getRoute()))
                .toList();
    }
}
