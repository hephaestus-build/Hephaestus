package de.tum.cit.aet.hephaestus.context.integrations.slack.declaration.item;

import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountMembershipQuery;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.MessageTeams;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.ItemAccess;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads.Snapshot;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.SyncRun;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkRead;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackRequests;
import de.tum.cit.aet.hephaestus.context.integrations.slack.declaration.SlackSync;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackAccess.Scope;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackParts;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.SlackReplies;
import de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item.ThreadItemSource;
import de.tum.cit.aet.hephaestus.context.integrations.slack.sync.webhook.SlackMessageEvents;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.LinkHosts;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.net.URI;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true")
@RequiredArgsConstructor
class SlackIntegration implements Integration.Connect, WorkRead<Void, Void, Scope> {
    // Sync can erase a channel. Erasure needs the evidence readers that this bean registers.
    private final ObjectProvider<SlackSync> scheduler;
    private final SlackParts threads;

    private final ThreadItemSource pins;

    @Override
    public ThreadItemSource pins() {
        return pins;
    }

    @Override
    public ThreadItemSource permissions() {
        return pins;
    }

    @Override
    public boolean paused(ItemRef item) {
        return pins.paused(item);
    }

    @Bean
    Integration<Void, Void, SlackMessageEvents.Delivery, Scope> slackIntegrationProvider(
            SlackReplies replies,
            MessageTeams teams,
            AccountIdentityQuery identities,
            AccountMembershipQuery members,
            LinkHosts hosts) {
        return new Integration<>(
                this,
                this,
                Scope::new,
                new SlackMessageEvents(teams, identities, members, hosts),
                replies.declarations());
    }

    @Override
    public String provider() {
        return "slack";
    }

    @Override
    public Integration.Server inspect(ConnectionClient client) {
        return client.send(SlackRequests.AUTH, client.receiver());
    }

    @Override
    public Set<Read<?, ?>> reads() {
        return SlackRequests.READS;
    }

    @Override
    public String schedule() {
        return scheduler.getObject().schedule();
    }

    @Override
    public boolean sourcesWait(Receiver receiver) {
        return scheduler.getObject().sourcesWait(receiver);
    }

    @Override
    public boolean initialOnResume() {
        return true;
    }

    @Override
    public void sync(SyncRun<Void, Void> run) {
        scheduler.getObject().sync(run);
    }

    @Override
    public ItemParts<Scope> parts() {
        return threads;
    }

    @Override
    public Optional<Integration.State> current(ConnectionClient client, String item, Optional<String> thread) {
        return threads.current(client.principal(), Long.parseLong(item), thread.orElse(""));
    }

    @Override
    public List<ItemContent> list(ItemAccess<Scope> access, int offset, int limit) {
        return threads.list(access, offset, limit);
    }

    @Override
    public long count(ItemAccess<Scope> access) {
        return threads.count(access);
    }

    @Override
    public Optional<ItemContent> get(ItemAccess<Scope> access, String id) {
        return threads.get(access, id);
    }

    @Override
    public Optional<ItemContent> evidence(ItemAccess<Scope> access, Snapshot snapshot) {
        return get(access, snapshot.item()).filter(value -> value.version().equals(snapshot.evidenceVersion()));
    }

    @Override
    public Optional<ItemContent.Destination> destination(URI origin, URI link) {
        return SlackParts.destination(link);
    }

    @Override
    public Optional<Address> parse(ItemAccess<Scope> access, URI origin, URI link) {
        return threads.parse(access, link);
    }

    @Override
    public URI link(ItemAccess<Scope> access, URI origin, Address target) {
        return threads.link(access, target);
    }
}
