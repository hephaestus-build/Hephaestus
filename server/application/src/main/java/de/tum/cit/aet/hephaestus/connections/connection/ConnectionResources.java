package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository.WorkspaceConfigRow;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionSettingsType;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.provider.HeldResources;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSet;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What a connection holds at its provider, and how two such resources relate. It changes nothing. */
@Service
public class ConnectionResources {
    private final ConnectionRepository connections;
    private final ConnectionWebhooks webhooks;
    private final CredentialReader credentials;
    private final Map<IntegrationKind, HeldResources> held;

    public ConnectionResources(
            ConnectionRepository connections,
            ConnectionWebhooks webhooks,
            CredentialReader credentials,
            List<ConnectionSettingsType> connectable,
            List<HeldResources> held) {
        this.connections = connections;
        this.webhooks = webhooks;
        this.credentials = credentials;
        this.held = held.stream().collect(Collectors.toUnmodifiableMap(HeldResources::kind, Function.identity()));
        // The start fails, because a removal without an answer could reach what a live connection uses.
        Set<IntegrationKind> unanswered = connectable.stream()
                .map(ConnectionSettingsType::kind)
                .filter(kind -> !this.held.containsKey(kind))
                .collect(Collectors.toCollection(TreeSet::new));
        if (!unanswered.isEmpty())
            throw new IllegalStateException(
                    "No bean says what these connections hold at their provider: " + unanswered);
    }

    HeldResources held(IntegrationKind kind) {
        return Objects.requireNonNull(held.get(kind));
    }

    /** What {@code config} and {@code credential} name at the provider. It leaves out the webhooks. */
    public List<Resource> namedBy(
            WorkspaceConnectionRef ref, ConnectionConfig config, @Nullable CredentialBundle credential) {
        return namedBy(ref.kind(), config, credential);
    }

    List<Resource> namedBy(IntegrationKind kind, ConnectionConfig config, @Nullable CredentialBundle credential) {
        return held(kind).of(config, credential).stream()
                .sorted(Comparator.comparing(Resource::identity))
                .toList();
    }

    /** The resources of a connection's webhooks. */
    List<Resource> hookResources(IntegrationKind kind, ConnectionConfig config, WebhookSet set) {
        return set.hooks().stream()
                .map(hook -> hookResource(kind, config, set, hook))
                .sorted(Comparator.comparing(Resource::identity))
                .toList();
    }

    Resource hookResource(IntegrationKind kind, ConnectionConfig config, WebhookSet set, WebhookSet.Hook hook) {
        return held(kind).hook(config, set, hook);
    }

    /** Everything that the connection holds at its provider: what its settings and credential name, and its webhooks. */
    @Transactional(readOnly = true)
    public List<Resource> held(Connection connection) {
        return heldBy(connection, retainedCredential(connection));
    }

    @Transactional(readOnly = true)
    public List<Resource> held(Connection connection, @Nullable CredentialBundle credential) {
        return heldBy(connection, credential);
    }

    private List<Resource> heldBy(Connection connection, @Nullable CredentialBundle credential) {
        return Stream.concat(
                        namedBy(connection.toRef(), connection.getConfig(), credential).stream(),
                        hookResources(connection.getKind(), connection.getConfig(), webhooks.of(connection)).stream())
                .toList();
    }

    /** The connections in any state and workspace that hold {@code hook}. */
    List<Connection> hookOwners(Resource hook) {
        return hook.type().hookTarget().stream()
                .flatMap(target -> webhooks.holders(target, hook.resourceId()).stream())
                .flatMap(holder ->
                        connections.findByIdAndWorkspaceId(holder.connectionId(), holder.workspaceId()).stream()
                                .filter(owner -> owner.getKind() == hook.kind())
                                .filter(owner -> hookResource(
                                                owner.getKind(), owner.getConfig(), WebhookSet.NONE, holder.hook())
                                        .identity()
                                        .equals(hook.identity())))
                .toList();
    }

    /** Whether a removal of {@code target} can take {@code owned} away. */
    boolean overlaps(Resource owned, Resource target) {
        return owned.identity().equals(target.identity())
                || (owned.kind() == target.kind() && held(owned.kind()).overlaps(owned, target));
    }

    List<Resource> withLessExact(List<Resource> resources) {
        var identities = new ArrayList<>(resources);
        for (Resource resource : resources)
            identities.addAll(held(resource.kind()).lessExact(resource));
        return identities;
    }

    /** What the connection of {@code owner} holds now, except what only its credential names. */
    List<Resource> current(WorkspaceConfigRow owner) {
        var set = owner.config().holdsHooks()
                ? webhooks.find(owner.workspaceId(), owner.connectionId())
                : WebhookSet.NONE;
        return Stream.concat(
                        namedBy(owner.kind(), owner.config(), null).stream(),
                        hookResources(owner.kind(), owner.config(), set).stream())
                .toList();
    }

    /** Whether {@code current}, what an active connection holds, replaces {@code old}. */
    public boolean replaces(List<Resource> current, Resource old) {
        if (old.type() == ProviderResourceAdapter.ResourceType.REGISTRATION) {
            return old.ownershipHash() != null
                    && current.stream()
                            .anyMatch(resource -> resource.ownershipHash() != null
                                    && !resource.ownershipHash().equals(old.ownershipHash()));
        }
        // A project webhook is replaced only by a webhook on the same project.
        return current.stream()
                        .anyMatch(resource -> resource.type() == old.type()
                                && (old.type() != ProviderResourceAdapter.ResourceType.PROJECT_HOOK
                                        || resource.parentId().equals(old.parentId())))
                && current.stream().noneMatch(resource -> overlaps(resource, old));
    }

    /**
     * The credential that may remove {@code target}, from the first of {@code owners} that has one. An owner can have
     * ended, and it keeps its credential for this for a limited time. The settings and the credential come from one
     * read, so a credential never goes to an address that it does not belong to.
     */
    public Optional<CredentialBundle> removalCredential(Resource target, List<WorkspaceConnectionRef> owners) {
        return owners.stream()
                .flatMap(
                        owner -> connections.findByIdAndWorkspaceId(owner.connectionId(), owner.workspaceId()).stream())
                .flatMap(owner -> held(target.kind())
                        .removalCredential(
                                target, owner.getConfig(), () -> Optional.ofNullable(retainedCredential(owner)))
                        .stream())
                .findFirst();
    }

    public @Nullable CredentialBundle retainedCredential(Connection connection) {
        try {
            return credentials.retainedForRemoval(connection).orElse(null);
        } catch (CredentialUnreadableException | MissingCredentialKeyException unreadable) {
            return null;
        }
    }
}
