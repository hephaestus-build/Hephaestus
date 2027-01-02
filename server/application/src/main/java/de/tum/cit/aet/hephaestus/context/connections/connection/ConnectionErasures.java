package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataErasure.Rows;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.connections.rules.ConnectionLife;
import de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.telemetry.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Erases the local data of a connection that ended, and records the end and the erasure. Each owner of the data
 * ({@link ConnectionDataErasure}) erases its rows; this class owns the order.
 */
@Component
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class ConnectionErasures implements SmartInitializingSingleton {
    private static final Logger log = LoggerFactory.getLogger(ConnectionErasures.class);

    // Providers, because an owner of rows can itself read connections.
    private final OwnerScope scope;
    private final ObjectProvider<ConnectionDataErasure> owners;
    private final ObjectProvider<ConnectionStrategy> strategies;
    private final ConversationContextLocks context;
    private final PrivacyJournal journal;
    private final ConnectionRepository connections;
    private final ConnectionErasureStep step;
    private final Clock clock;

    /** A provider that this server can connect, but whose data nobody erases, stops the start. */
    @Override
    public void afterSingletonsInstantiated() {
        strategies.stream().map(ConnectionStrategy::kind).forEach(this::ownersOf);
    }

    /** A purge or a restore must finish in the caller's transaction, or roll back with it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(WorkspaceConnectionRef ref) {
        OrganizationJobs.workspace(ref.workspaceId()).run(() -> eraseAll(ref));
    }

    private void eraseAll(WorkspaceConnectionRef ref) {
        scope.keepWorkspaceJob(ref.workspaceId());
        step.requireNoSharedData(ref);
        var ordered = ownersOf(ref.kind());
        ordered.forEach(owner -> owner.hold(ref));
        context.exclude(List.of(ref.workspaceId()));
        for (var owner : ordered) {
            ErasureProgress progress;
            do {
                progress = owner.erase(ref);
            } while (progress == ErasureProgress.MORE);
        }
        step.recordErasure(ref);
    }

    /**
     * The rows of the connection are erased already, and a store outside this database can be older than they are. A
     * recovery calls this with no transaction of its own, and the owners need one.
     */
    @Transactional
    public void repeatOutside(WorkspaceConnectionRef ref, Instant erasedAt) {
        OrganizationJobs.workspace(ref.workspaceId()).run(() -> repeat(ref, erasedAt));
    }

    private void repeat(WorkspaceConnectionRef ref, Instant erasedAt) {
        scope.keepWorkspaceJob(ref.workspaceId());
        owners.orderedStream()
                .filter(owner -> owner.covers(ref.kind()))
                .forEach(owner -> owner.repeatOutside(ref, erasedAt));
    }

    /**
     * What a disconnect does now, or nothing if this instance does not run the integration. The disconnect of an ended
     * connection only erases its data, so it leaves no step at the provider.
     *
     * @param tokenEnds whether the disconnect revokes the access token itself ({@link EndingTokens})
     */
    Optional<DisconnectEffects> effects(
            IntegrationKind kind, boolean ended, boolean appInstallation, boolean tokenEnds) {
        return strategies.stream()
                .filter(strategy -> strategy.kind().equals(kind))
                .findFirst()
                .map(strategy -> {
                    var steps = EnumSet.noneOf(ProviderStep.class);
                    if (!ended) steps.addAll(strategy.stepsAfterDisconnect(appInstallation));
                    if (tokenEnds) steps.remove(ProviderStep.REVOKE_ACCESS_TOKEN);
                    return effects(kind, steps);
                });
    }

    /** What a disconnect erases and keeps, from the owners that erase, with the steps that it leaves at the provider. */
    DisconnectEffects effects(IntegrationKind kind, Set<ProviderStep> atProvider) {
        var erased = EnumSet.noneOf(Erased.class);
        var kept = EnumSet.of(Kept.PROVIDER_CONTENT, Kept.WORKSPACE, Kept.CONVERSATIONS, Kept.CONNECTION_HISTORY);
        for (var owner : ownersOf(kind)) {
            erased.addAll(owner.erases(kind));
            kept.addAll(owner.keeps(kind));
        }
        return new DisconnectEffects(List.copyOf(erased), List.copyOf(kept), List.copyOf(atProvider));
    }

    /** Whether the date of an ended connection has come and its data is still there. */
    boolean isDue(@Nullable Instant eraseAfter) {
        return ConnectionLife.isDue(eraseAfter, clock.instant());
    }

    /** Confirms the record of an erasure that an earlier transaction committed. */
    void confirmPending(long workspaceId, long connectionId) {
        journal.confirmPending(PrivacyJournalKind.CONNECTION_ERASED, target(workspaceId, connectionId));
    }

    private List<ConnectionDataErasure> ownersOf(IntegrationKind kind) {
        var ordered = new ArrayList<ConnectionDataErasure>();
        for (Rows rows : Rows.values()) {
            var found = owners.orderedStream()
                    .filter(owner -> owner.rows() == rows && owner.covers(kind))
                    .toList();
            if (found.isEmpty() || (rows == Rows.SOURCE && found.size() != 1))
                throw new IllegalStateException("A " + kind + " connection needs "
                        + (rows == Rows.SOURCE ? "exactly one" : "at least one") + " owner of its "
                        + rows + " rows, but " + found.size() + " exist");
            ordered.addAll(found);
        }
        return ordered;
    }

    static Map<String, Object> target(long workspaceId, long connectionId) {
        return Map.of("workspaceId", workspaceId, "connectionId", connectionId);
    }

    /**
     * Records that the connection ended and until when its data stays. An erasure recovery manifest lists this record, so
     * a restore ends the connection again also when its erasure had not run yet.
     *
     * @param removalOwed whether the end also has to remove what the connection installed at the provider
     */
    void recordEnd(long workspaceId, long connectionId, Instant eraseAfter, boolean removalOwed) {
        journal.record(
                PrivacyJournalKind.CONNECTION_REMOVED,
                Map.of(
                        "workspaceId",
                        workspaceId,
                        "connectionId",
                        connectionId,
                        "eraseAfter",
                        eraseAfter,
                        "providerResourceCleanupOwed",
                        removalOwed));
        TransactionCallbacks.afterCommit(() -> log.atInfo()
                .addKeyValue("event.name", "connection.removed")
                .addKeyValue("connection.id", connectionId)
                .addKeyValue("connection.erase_after", eraseAfter)
                .addKeyValue("connection.provider_resource_cleanup_owed", removalOwed)
                .addKeyValue(StructuredLogKeys.WORKSPACE_ID, workspaceId)
                .log("Connection ended; its local data waits for its erasure"));
    }

    /** Records that a reconnect keeps the data of a connection that had ended, so a restore does not erase it. */
    void recordKept(long workspaceId, long connectionId) {
        journal.record(PrivacyJournalKind.CONNECTION_KEPT, target(workspaceId, connectionId));
    }

    /** One pass starts at the first owner. A different life on the same row must start there too. */
    public Outcome eraseDue(long workspaceId, long connectionId) {
        return OrganizationJobs.workspace(workspaceId).call(() -> eraseOwners(workspaceId, connectionId));
    }

    private Outcome eraseOwners(long workspaceId, long connectionId) {
        var ended =
                connections.findByIdAndWorkspaceId(connectionId, workspaceId).orElse(null);
        if (ended == null || !isDue(ended.getEraseAfter())) return Outcome.SKIPPED;
        long generation = ended.getLifecycleGeneration();
        for (var owner : ownersOf(ended.getKind())) {
            var outcome = step.eraseDue(workspaceId, connectionId, generation, owner);
            if (outcome != Outcome.DONE) return outcome;
        }
        return Outcome.DONE;
    }

    public enum Outcome {
        SKIPPED,
        MORE,
        DONE
    }
}
