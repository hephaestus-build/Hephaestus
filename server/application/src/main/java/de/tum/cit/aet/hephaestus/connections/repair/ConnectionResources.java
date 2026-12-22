package de.tum.cit.aet.hephaestus.connections.repair;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.api.ApiCredentialProvider.CredentialBundle;
import de.tum.cit.aet.hephaestus.connections.api.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.api.HookSet;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionHooks;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderResourceAdapter.Resource;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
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
    private final ConnectionHooks hooks;
    private final CredentialReader credentials;
    private final Map<IntegrationKind, HeldResources> held;

    public ConnectionResources(
            ConnectionRepository connections,
            ConnectionHooks hooks,
            CredentialReader credentials,
            List<HeldResources> held) {
        this.connections = connections;
        this.hooks = hooks;
        this.credentials = credentials;
        this.held = held.stream().collect(Collectors.toUnmodifiableMap(HeldResources::kind, Function.identity()));
        // The start fails, because a removal without an answer could reach what a live connection uses.
        Set<IntegrationKind> unanswered = EnumSet.allOf(IntegrationKind.class);
        unanswered.removeAll(this.held.keySet());
        if (!unanswered.isEmpty())
            throw new IllegalStateException(
                    "No bean says what these connections hold at their provider: " + unanswered);
    }

    HeldResources held(IntegrationKind kind) {
        return Objects.requireNonNull(held.get(kind));
    }

    /** What {@code config} and {@code credential} name at the provider. It leaves out the hooks. */
    public List<Resource> namedBy(IntegrationRef ref, ConnectionConfig config, @Nullable CredentialBundle credential) {
        return namedBy(ref.kind(), ref.instanceKey(), config, credential);
    }

    List<Resource> namedBy(
            IntegrationKind kind,
            @Nullable String instanceKey,
            ConnectionConfig config,
            @Nullable CredentialBundle credential) {
        return held(kind).of(instanceKey, config, credential).stream()
                .sorted(Comparator.comparing(Resource::identity))
                .toList();
    }

    /** The resources of a connection's hooks. */
    List<Resource> hookResources(IntegrationKind kind, ConnectionConfig config, HookSet set) {
        return set.hooks().stream()
                .map(hook -> hookResource(kind, config, set, hook))
                .sorted(Comparator.comparing(Resource::identity))
                .toList();
    }

    Resource hookResource(IntegrationKind kind, ConnectionConfig config, HookSet set, HookSet.Hook hook) {
        return held(kind).hook(config, set, hook);
    }

    /** Everything that the connection holds at its provider: what its settings and credential name, and its hooks. */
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
                        hookResources(connection.getKind(), connection.getConfig(), hooks.of(connection)).stream())
                .toList();
    }

    /** The connections in any state and workspace that hold {@code hook}. */
    List<Connection> hookOwners(Resource hook) {
        return hook.type().hookTarget().stream()
                .flatMap(target -> hooks.holders(target, hook.resourceId()).stream())
                .flatMap(holder ->
                        connections.findByIdAndWorkspaceId(holder.connectionId(), holder.workspaceId()).stream()
                                .filter(owner -> owner.getKind() == hook.kind())
                                .filter(owner -> hookResource(
                                                owner.getKind(), owner.getConfig(), HookSet.NONE, holder.hook())
                                        .identity()
                                        .equals(hook.identity())))
                .toList();
    }

    /** The bot user that a connection with {@code config} signed in, if its kind records its authorizations. */
    Optional<HeldResources.AuthorizedBot> authorizedBot(ConnectionConfig config) {
        return held(config.kind()).authorizedBot(config);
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
    @Transactional(readOnly = true)
    public List<Resource> current(IntegrationKind kind, ConnectionProviderRepairRepository.OwnerRow owner) {
        var set = owner.config().holdsHooks() ? hooks.find(owner.workspaceId(), owner.connectionId()) : HookSet.NONE;
        return Stream.concat(
                        namedBy(kind, owner.instanceKey(), owner.config(), null).stream(),
                        hookResources(kind, owner.config(), set).stream())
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
        // A project hook is replaced only by a hook on the same project.
        return current.stream()
                        .anyMatch(resource -> resource.type() == old.type()
                                && (old.type() != ProviderResourceAdapter.ResourceType.PROJECT_HOOK
                                        || resource.parentId().equals(old.parentId())))
                && current.stream().noneMatch(resource -> overlaps(resource, old));
    }

    public @Nullable CredentialBundle retainedCredential(Connection connection) {
        try {
            return credentials.retainedForTeardown(connection).orElse(null);
        } catch (CredentialUnreadableException | MissingCredentialKeyException unreadable) {
            return null;
        }
    }
}
