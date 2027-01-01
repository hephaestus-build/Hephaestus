package de.tum.cit.aet.hephaestus.context.integrations.figma.sync.webhooks.ingress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.context.connections.connection.RemovalCredentials;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials;
import de.tum.cit.aet.hephaestus.context.connections.connection.StoredCredentials.StoredCredential;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResourceAdapter.Removal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookRoutingProperties;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSet;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup.Binding;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup.Plan;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WebhookSetup.Reason;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.FigmaScopes;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.client.FigmaWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaConfig;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaHeldResources;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class FigmaSubscriptionsTest {
    private static final String ENDPOINT = "https://work.example/webhooks/figma/registered";
    private final JsonMapper json = JsonMapper.builder().build();
    private final FigmaScopes scopes = mock();
    private final StoredCredentials connections = mock();
    private final ConnectionFencingToken expected = new ConnectionFencingToken(2, IntegrationKind.FIGMA, 3, 7);
    private final FigmaWebhookClient client = mock();
    private final InstanceWebhooks instance = mock();
    private final FigmaDeliveries deliveries =
            new FigmaDeliveries(new WebhookRoutingProperties(UUID.randomUUID().toString(), null), json, mock());
    private final FigmaWebhookSetup setup =
            new FigmaWebhookSetup(scopes, deliveries, connections, client, mock(), instance, mock());
    private final UUID app = UUID.randomUUID();
    private final OAuthToken grant = new OAuthToken(app, "access", "renew", Instant.MAX);
    private final UUID registration = UUID.randomUUID();
    private final String route = deliveries.signingKey().orElseThrow().id() + "/" + registration;
    private final WorkspaceConnectionRef owner = new WorkspaceConnectionRef(IntegrationKind.FIGMA, 1, "writer", 2);
    private final FigmaConfig config = new FigmaConfig(app, "writer", false, null);
    private final UUID selection = UUID.randomUUID();
    private final WebhookSet.Hook comment = hook("100", selection, "abc", "FILE_COMMENT");
    private final WebhookSet.Hook change = hook("101", selection, "abc", "FILE_UPDATE");
    private final WebhookSet.Hook removed = hook("102", UUID.randomUUID(), "xyz", "FILE_UPDATE");
    private final WebhookSet stored =
            new WebhookSet(registration, WebhookSet.Target.SUBSCRIPTION, route, List.of(comment, change, removed));
    private final Binding binding = new Binding(owner, 3, 7, config, null, Set.of(), stored);

    private static WebhookSet.Hook hook(String id, UUID selection, String key, String event) {
        return new WebhookSet.Hook(
                UUID.randomUUID(),
                null,
                id,
                ProviderResource.fingerprint(ENDPOINT + id),
                selection + "/file:" + key + "/" + event);
    }

    private void live(String id, String key, String event) {
        var reply = json.createObjectNode()
                .put("id", id)
                .put("status", "ACTIVE")
                .put("context", "FILE")
                .put("context_id", key)
                .put("endpoint", ENDPOINT + id)
                .put("event_type", event);
        when(client.read(grant, id)).thenReturn(reply);
        when(instance.recognizes(ENDPOINT + id)).thenReturn(true);
    }

    @Test
    void deselectingOneFileKeepsBothSubscriptionsOnTheOtherAndRejectsAnOldBinding() {
        when(connections.require(1, expected, IntegrationKind.FIGMA, ConnectionPurpose.WORK))
                .thenReturn(new StoredCredential(mock(), grant))
                .thenThrow(new ConnectionEndedException(1));
        when(scopes.selected(new Receiver(1, 2))).thenReturn(Map.of(selection, "file:abc"));
        live("100", "abc", "FILE_COMMENT");
        live("101", "abc", "FILE_UPDATE");
        live("102", "xyz", "FILE_UPDATE");
        assertThat(setup.subscriptionsComplete(binding)).contains(false);
        assertThat(setup.plan(binding, true)).isInstanceOfSatisfying(Plan.Change.class, plan -> {
            assertThat(plan.registration()).isEqualTo(registration);
            assertThat(plan.delivering()).containsExactlyInAnyOrder(comment.id(), change.id());
            assertThat(plan.create()).isEmpty();
        });
        assertThat(setup.plan(binding, true)).isEqualTo(new Plan.Keep(Reason.NOT_USABLE));
    }

    @Test
    void neverReadsWebhooksWithAnotherAppsGrant() {
        var other = new OAuthToken(UUID.randomUUID(), "access", "renew", Instant.MAX);
        when(connections.require(1, expected, IntegrationKind.FIGMA, ConnectionPurpose.WORK))
                .thenReturn(new StoredCredential(mock(), other));
        assertThat(setup.plan(binding, true)).isEqualTo(new Plan.Keep(Reason.NOT_USABLE));
        verifyNoInteractions(client);
    }

    @Test
    void removalRequiresTheNativeIdEndpointScopeAndEventToStillMatch() {
        ObjectProvider<RemovalCredentials> credentials = mock();
        RemovalCredentials tokens = mock();
        when(credentials.getObject()).thenReturn(tokens);
        var resources = new FigmaResources(credentials, instance, client);
        var target = new FigmaHeldResources().hook(config, stored, removed);
        var owners = List.of(owner);
        when(tokens.removalCredential(target, owners)).thenReturn(Optional.of(grant));
        when(instance.isRemovable(ENDPOINT + "102")).thenReturn(true);
        live("102", "other", "FILE_UPDATE");
        assertThat(resources.remove(target, owners, () -> true)).isEqualTo(Removal.DIFFERENT_OWNER);
        live("102", "xyz", "FILE_COMMENT");
        assertThat(resources.remove(target, owners, () -> true)).isEqualTo(Removal.DIFFERENT_OWNER);
        live("102", "xyz", "FILE_UPDATE");
        assertThat(resources.remove(target, owners, () -> false)).isEqualTo(Removal.CANCELLED);
        verify(client, never()).delete(grant, "102");
        assertThat(resources.remove(target, owners, () -> true)).isEqualTo(Removal.TERMINAL_SUCCESS);
        verify(client).delete(grant, "102");
    }
}
