package de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.RemovalCredentials;
import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResource.ResourceType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.credential.GitLabTokenRotationClient.Credentials;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.webhooks.ingress.GitLabWebhookClient.WebhookInfo;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.http.BlockedAddressException;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.codec.CodecException;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClientException;
import org.springframework.web.reactive.function.client.WebClientResponseException;

@Component
@ConditionalOnServerRole
public class GitLabResourceAdapter implements ProviderResourceAdapter {
    private final ObjectProvider<GitLabWebhookClient> clients;
    private final ObjectProvider<GitLabTokenRotationClient> tokens;
    private final RemovalCredentials credentials;
    private final InstanceWebhooks webhooks;

    public GitLabResourceAdapter(
            ObjectProvider<GitLabWebhookClient> clients,
            ObjectProvider<GitLabTokenRotationClient> tokens,
            RemovalCredentials credentials,
            InstanceWebhooks webhooks) {
        this.clients = clients;
        this.tokens = tokens;
        this.credentials = credentials;
        this.webhooks = webhooks;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    /** The project of a parent that {@link GitLabHeldResources#projectParent} wrote, or empty for a group parent. */
    private static Optional<Long> projectOf(String parentId) {
        int slash = parentId.indexOf('/');
        return slash < 0 ? Optional.empty() : Optional.of(Long.parseLong(parentId.substring(slash + 1)));
    }

    @Override
    public boolean isPastedToken(ProviderResource resource) {
        return resource.type() == ResourceType.BOT_TOKEN;
    }

    @Override
    public Removal remove(
            ProviderResource resource, List<WorkspaceConnectionRef> owners, BooleanSupplier beforeDispatch) {
        return isPastedToken(resource)
                ? revoke(resource, owners, beforeDispatch)
                : removeWebhook(resource, owners, beforeDispatch);
    }

    private Removal revoke(
            ProviderResource resource, List<WorkspaceConnectionRef> owners, BooleanSupplier beforeDispatch) {
        GitLabTokenRotationClient client = tokens.getIfAvailable();
        if (client == null || owners.isEmpty()) return Removal.NEEDS_AUTHORIZATION;
        if (!(credentials.removalCredential(resource, owners).orElse(null) instanceof BearerToken bearer))
            return Removal.NEEDS_AUTHORIZATION;
        var token = new Credentials(owners.getFirst().workspaceId(), resource.origin(), bearer.token());
        try {
            // After a lost answer, only this read can tell that the token ended: the request is not sent again.
            client.probe(token);
            return client.revokeToken(token, permit(beforeDispatch)) ? Removal.ENDED : Removal.AWAITING_CONFIRMATION;
        } catch (CancellationException refused) {
            return Removal.CANCELLED;
        } catch (IllegalArgumentException refused) {
            return Removal.ADDRESS_REFUSED;
        } catch (WebClientResponseException answer) {
            if (answer.getStatusCode().value() == 401) return Removal.ENDED;
            // GitLab decided, so the token still works and only a person can revoke it.
            return answer.getStatusCode().is4xxClientError()
                    ? Removal.NEEDS_AUTHORIZATION
                    : Removal.AWAITING_CONFIRMATION;
        } catch (RuntimeException failure) {
            if (failure instanceof ProviderReply.ThrottleException) return Removal.LIMITED;
            if (refusesAddress(failure)) return Removal.ADDRESS_REFUSED;
            if (isUnconfirmed(failure)) return Removal.AWAITING_CONFIRMATION;
            throw failure;
        }
    }

    private static ProviderWriteGuard permit(BooleanSupplier beforeDispatch) {
        return operation -> {
            if (!beforeDispatch.getAsBoolean()) throw new CancellationException("The removal has no permit");
        };
    }

    private Removal removeWebhook(
            ProviderResource resource, List<WorkspaceConnectionRef> owners, BooleanSupplier beforeDispatch) {
        GitLabWebhookClient client = clients.getIfAvailable();
        if (client == null
                || !(credentials.removalCredential(resource, owners).orElse(null) instanceof BearerToken bearer))
            return Removal.NEEDS_AUTHORIZATION;
        try {
            return remove(client, resource, bearer, beforeDispatch);
        } catch (RuntimeException failure) {
            if (refusesCredential(failure)) return Removal.NEEDS_AUTHORIZATION;
            if (failure instanceof ProviderReply.ThrottleException) return Removal.LIMITED;
            if (refusesAddress(failure)) return Removal.ADDRESS_REFUSED;
            if (isUnconfirmed(failure)) return Removal.AWAITING_CONFIRMATION;
            throw failure;
        }
    }

    /** GitLab answers 401 for a dead token and 403 for one without the scope or the role that the call needs. */
    private static boolean refusesCredential(RuntimeException failure) {
        return failure instanceof WebClientResponseException answer
                && (answer.getStatusCode().value() == 401
                        || answer.getStatusCode().value() == 403);
    }

    /** A private address in the URL is refused before the call, and one behind a host name when the call connects. */
    private static boolean refusesAddress(RuntimeException failure) {
        return failure instanceof GitLabWebhookClient.NotSentException
                || ProviderReply.causeOf(failure, BlockedAddressException.class) != null;
    }

    /**
     * Whether {@code failure} is a request that failed, timed out, waits for the end of a limit or was not sent, or an
     * answer that the client cannot read.
     */
    private static boolean isUnconfirmed(RuntimeException failure) {
        return failure instanceof WebClientException
                || failure instanceof ProviderReply.ThrottleException
                || failure instanceof GitLabWebhookClient.NotSentException
                || failure instanceof CodecException
                // Reactor's block(Duration) has no exception type of its own for its timeout.
                || (failure instanceof IllegalStateException && failure.getCause() instanceof TimeoutException);
    }

    private Removal remove(
            GitLabWebhookClient client, ProviderResource resource, BearerToken bearer, BooleanSupplier beforeDispatch) {
        Optional<Long> project = projectOf(resource.parentId());
        List<WebhookInfo> hooks;
        try {
            hooks = project.isPresent()
                    ? client.listProjectWebhooksWithCredentials(resource.origin(), bearer.token(), project.get())
                    : client.listGroupWebhooksWithCredentials(
                            resource.origin(), bearer.token(), Long.parseLong(resource.parentId()));
        } catch (WebClientResponseException.NotFound hidden) {
            // GitLab deletes a project's webhooks with the project. A 404 alone can also hide a project the token lost,
            // so only a group the same token still reads proves the project gone. A project moved out of the group
            // keeps its webhook, but that webhook posts to a route that admits only the group's projects.
            if (project.isPresent()) {
                long group = Long.parseLong(
                        resource.parentId().substring(0, resource.parentId().indexOf('/')));
                if (client.groupReadableWithCredentials(resource.origin(), bearer.token(), group)
                        && !client.projectReadableWithCredentials(resource.origin(), bearer.token(), project.get())) {
                    return Removal.VERIFIED_ABSENT;
                }
            }
            throw hidden;
        }
        var target = hooks.stream()
                .filter(hook -> Long.toString(hook.id()).equals(resource.resourceId()))
                .findFirst();
        if (target.isEmpty()) return Removal.VERIFIED_ABSENT;
        if (resource.ownershipHash() == null) return Removal.NEEDS_AUTHORIZATION;
        boolean owned = resource.ownershipHash()
                .equals(ProviderResource.fingerprint(target.get().url()));
        if (!owned) return Removal.DIFFERENT_OWNER;
        if (!webhooks.isRemovable(target.get().url())) return Removal.ADMIN_CONFIRMATION;
        ProviderWriteGuard permit = permit(beforeDispatch);
        try {
            boolean completed = project.isPresent()
                    ? client.deregisterProjectWebhookWithCredentials(
                            resource.origin(),
                            bearer.token(),
                            project.get(),
                            target.get().id(),
                            permit)
                    : client.deregisterGroupWebhookWithCredentials(
                            resource.origin(),
                            bearer.token(),
                            Long.parseLong(resource.parentId()),
                            target.get().id(),
                            permit);
            return completed ? Removal.TERMINAL_SUCCESS : Removal.AWAITING_CONFIRMATION;
        } catch (CancellationException refused) {
            return Removal.CANCELLED;
        }
    }

    @Override
    public Discovery discoverRegistration(ProviderResource registration, List<WorkspaceConnectionRef> owners) {
        GitLabWebhookClient client = clients.getIfAvailable();
        if (client == null
                || !(credentials.removalCredential(registration, owners).orElse(null) instanceof BearerToken bearer))
            return new Discovery.NotAuthorized();
        try {
            return new Discovery.Found(created(client, registration, bearer));
        } catch (RuntimeException failure) {
            if (refusesCredential(failure)) return new Discovery.NotAuthorized();
            if (isUnconfirmed(failure)) return new Discovery.Unconfirmed();
            throw failure;
        }
    }

    private List<ProviderResource> created(
            GitLabWebhookClient client, ProviderResource registration, BearerToken bearer) {
        Optional<Long> project = projectOf(registration.parentId());
        var hooks = project.isPresent()
                ? client.listProjectWebhooksWithCredentials(registration.origin(), bearer.token(), project.get())
                : client.listGroupWebhooksWithCredentials(
                        registration.origin(), bearer.token(), Long.parseLong(registration.parentId()));
        return hooks.stream()
                .filter(hook -> registration.ownershipHash() != null
                        && registration.ownershipHash().equals(ProviderResource.fingerprint(hook.url())))
                .map(hook -> new ProviderResource(
                        kind(),
                        registration.origin(),
                        project.isPresent() ? ResourceType.PROJECT_HOOK : ResourceType.GROUP_HOOK,
                        registration.parentId(),
                        Long.toString(hook.id()),
                        registration.ownershipHash()))
                .toList();
    }
}
