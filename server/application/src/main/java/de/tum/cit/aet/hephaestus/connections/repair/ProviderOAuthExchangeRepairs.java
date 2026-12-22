package de.tum.cit.aet.hephaestus.connections.repair;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionTarget;
import de.tum.cit.aet.hephaestus.connections.api.OAuthExchangeRepair;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.ResourceType;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProviderOAuthExchangeRepairs implements OAuthExchangeRepair {
    private static final Logger log = LoggerFactory.getLogger(ProviderOAuthExchangeRepairs.class);

    private final ProviderResourceRepairRepository repairs;
    private final ConnectionProviderRepairRepository references;
    private final ConnectionRepository connections;
    private final ProviderResourceRepairs coordination;
    private final Clock clock;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public ProviderOAuthExchangeRepairs(
            ProviderResourceRepairRepository repairs,
            ConnectionProviderRepairRepository references,
            ConnectionRepository connections,
            ProviderResourceRepairs coordination,
            Clock clock) {
        this.repairs = repairs;
        this.references = references;
        this.connections = connections;
        this.coordination = coordination;
        this.clock = clock;
    }

    @Override
    @Transactional
    public UUID begin(ConnectionTarget target) {
        if (target.kind() != IntegrationKind.SLACK) throw new IllegalArgumentException("Not a Slack exchange");
        // The exchange calls Slack across transactions, so none starts during a migration.
        if (!repairs.maintenanceBarrierLifted()) throw new MaintenanceInProgressException();
        var resource = new Resource(
                IntegrationKind.SLACK,
                "https://slack.com",
                ResourceType.OAUTH_EXCHANGE,
                target.instanceKey() == null ? "" : target.instanceKey(),
                UUID.randomUUID().toString(),
                null);
        coordination.coordinate(List.of(resource));
        if (target.connectionId() == null) {
            // A first connection has no row that could own the evidence, so only an instance admin sees and
            // releases it.
            var unowned = repairs.save(new ProviderResourceRepair(resource, clock.instant()));
            log.info(
                    "Started a first Slack authorization: workspaceId={}, repairId={}",
                    target.workspaceId(),
                    unowned.getId());
            return unowned.getId();
        }
        if (connections
                .findAndLockLifecycleConnection(target.connectionId(), target.workspaceId())
                .isEmpty()) {
            throw new IllegalStateException("The connection request was superseded");
        }
        var connection = connections
                .findByIdAndWorkspaceId(target.connectionId(), target.workspaceId())
                .orElseThrow();
        if (connection.getKind() != IntegrationKind.SLACK) throw new IllegalArgumentException("Not a Slack connection");
        if (!Objects.equals(connection.getInstanceKey(), target.instanceKey()))
            throw new IllegalStateException("The connection request was superseded");
        var row = repairs.save(new ProviderResourceRepair(resource, clock.instant()));
        references.save(new ConnectionProviderRepair(connection, row));
        return row.getId();
    }

    @Override
    @Transactional
    public void observed(UUID attemptId, String teamId, @Nullable String botUserId, String tokenFingerprint) {
        var row = repairs.findById(attemptId).orElseThrow();
        String bot = botUserId == null ? "*" : botUserId;
        var identities = new ArrayList<Resource>();
        identities.add(row.resource());
        identities.add(
                new Resource(IntegrationKind.SLACK, "https://slack.com", ResourceType.BOT_USER, teamId, bot, null));
        identities.add(new Resource(
                IntegrationKind.SLACK,
                "https://slack.com",
                ResourceType.BOT_TOKEN,
                teamId + "/" + bot,
                tokenFingerprint,
                null));
        coordination.coordinate(identities);
        Objects.requireNonNull(entityManager).refresh(row);
        row.observeOAuth(teamId, botUserId, tokenFingerprint, clock.instant());
    }

    @Override
    @Transactional
    public void uncertain(UUID attemptId) {
        var row = repairs.findById(attemptId).orElse(null);
        if (row == null) return;
        coordination.coordinate(List.of(row.resource()));
        Objects.requireNonNull(entityManager).refresh(row);
        requireExchange(row);
        if (row.getState() != ProviderResourceRepair.State.CONFIRMATION_REQUIRED)
            row.transition(ProviderResourceRepair.State.AWAITING_CONFIRMATION, clock.instant());
    }

    @Override
    @Transactional
    public void discard(UUID attemptId) {
        var row = repairs.findById(attemptId).orElse(null);
        if (row == null) return;
        coordination.coordinate(List.of(row.resource()));
        Objects.requireNonNull(entityManager).refresh(row);
        requireExchange(row);
        references.deleteAll(references.findByRepair_Id(attemptId));
        repairs.delete(row);
    }

    private static void requireExchange(ProviderResourceRepair row) {
        if (row.resource().type() != ResourceType.OAUTH_EXCHANGE)
            throw new IllegalArgumentException("Not an OAuth exchange attempt");
    }
}
