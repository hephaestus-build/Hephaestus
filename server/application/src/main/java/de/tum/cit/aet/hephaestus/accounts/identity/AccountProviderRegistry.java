package de.tum.cit.aet.hephaestus.accounts.identity;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.ScmIdentityLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.platform.security.ProviderNamespace;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
public class AccountProviderRegistry implements GitProviderRegistry {

    private static final String UNKNOWN = "UNKNOWN";

    /** The subject of a git provider link: the numeric id of a mirrored user, always within the range of a long. */
    private static final Pattern MIRROR_USER_KEY = Pattern.compile("[0-9]{1,18}");

    private final IdentityProviderLookup providers;
    private final ScmIdentityLookup users;
    private final IdentityProviderLookup.WorkspaceSources connections;
    private final IdentityProviderLookup.Registration namespaces;
    private final IdentityRepository identities;

    public AccountProviderRegistry(
            IdentityProviderLookup providers,
            ScmIdentityLookup users,
            IdentityProviderLookup.WorkspaceSources connections,
            IdentityProviderLookup.Registration namespaces,
            IdentityRepository identities) {
        this.providers = providers;
        this.users = users;
        this.connections = connections;
        this.namespaces = namespaces;
        this.identities = identities;
    }

    /**
     * Get-or-create the {@code identity_provider} row, committing in its OWN transaction ({@link
     * Propagation#REQUIRES_NEW}). This is required for correctness, not just isolation: account
     * provisioning inserts the {@code identity} (FK {@code sfk_identity_provider}) inside {@code
     * AccountJitCreator}'s {@code REQUIRES_NEW} transaction, which under READ_COMMITTED cannot see
     * an uncommitted {@code identity_provider} row. The first login on a not-yet-seen instance
     * (e.g. a self-hosted gitlab.lrz.de) would otherwise create the row in the outer login
     * transaction and then fail the FK from the inner JIT transaction. The provider row is
     * idempotent reference data (an SCM instance registration, reused across logins — exactly like
     * the env-seeded github.com / gitlab.com rows), so committing it independently of the login
     * outcome is correct.
     */
    @Override
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public long resolveProviderId(String providerTypeName, String baseUrl) {
        IdentityProviderType type = IdentityProviderType.valueOf(providerTypeName);
        if (type == IdentityProviderType.OIDC) {
            // The full issuer is the namespace: two realms on one host are two issuers.
            return providers.findId(type, baseUrl).orElseGet(() -> namespaces.registerIdentityProvider(type, baseUrl));
        }
        String origin = type.sourceOrigin(baseUrl)
                .orElseThrow(() -> new IllegalStateException("The login provider requires a valid server origin."));
        return providers
                .findByOrigin(type, origin)
                .map(IdentityProviderLookup.Provider::id)
                .orElseGet(() -> namespaces.registerIdentityProvider(type, origin));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Long> findProviderId(String providerTypeName, String baseUrl) {
        var type = IdentityProviderType.valueOf(providerTypeName);
        if (type == IdentityProviderType.OIDC) return providers.findId(type, baseUrl);
        return type.sourceOrigin(baseUrl)
                .flatMap(origin -> providers.findByOrigin(type, origin))
                .map(IdentityProviderLookup.Provider::id);
    }

    @Override
    @Transactional(readOnly = true)
    public String providerTypeName(@Nullable Long gitProviderId) {
        if (gitProviderId == null) {
            return UNKNOWN;
        }
        return providers.findById(gitProviderId).map(p -> p.type().name()).orElse(UNKNOWN);
    }

    @Override
    @Transactional(readOnly = true)
    public @Nullable String providerServerUrl(@Nullable Long gitProviderId) {
        if (gitProviderId == null) {
            return null;
        }
        return providers
                .findById(gitProviderId)
                .filter(provider ->
                        provider.type().sourceOrigin(provider.serverUrl()).isPresent())
                // An OIDC issuer keeps its path, so two realms on one host stay apart.
                .map(provider -> ProviderNamespace.of(provider.type().name(), provider.serverUrl())
                        .orElse(provider.serverUrl()))
                .orElse(null);
    }

    private static Optional<Long> nativeId(String subject) {
        try {
            return Optional.of(Long.parseLong(subject));
        } catch (NumberFormatException notAGitSubject) {
            return Optional.empty();
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Map<IdentityKey, IdentityProfile> profiles(Collection<IdentityKey> identities) {
        var requested = new HashSet<IdentityKey>();
        var providerIds = new HashSet<Long>();
        var nativeIds = new HashSet<Long>();
        for (var identity : identities) {
            if (!identity.providerTeamId().isEmpty()) continue;
            nativeId(identity.providerUserKey())
                    .filter(id -> identity.providerUserKey().equals(id.toString()))
                    .ifPresent(id -> {
                        requested.add(identity);
                        providerIds.add(identity.providerId());
                        nativeIds.add(id);
                    });
        }
        if (requested.isEmpty()) return Map.of();
        var result = new HashMap<IdentityKey, IdentityProfile>();
        for (var user : users.profiles(providerIds, nativeIds)) {
            var key = new IdentityKey(user.providerId(), Long.toString(user.nativeId()), "");
            if (requested.contains(key))
                result.put(
                        key,
                        new IdentityProfile(user.login(), user.displayName(), user.avatarUrl(), user.profileUrl()));
        }
        return Map.copyOf(result);
    }

    @Override
    @Transactional(readOnly = true)
    public boolean visibleInWorkspace(long providerId, long workspaceId) {
        var provider = providers.findById(providerId).orElse(null);
        if (provider == null) return false;
        var origin = provider.type().sourceOrigin(provider.serverUrl());
        if (origin.isEmpty()) return false;
        return connections.hasActiveSourceInstance(workspaceId, provider.type(), origin.get());
    }

    private record ActorKey(long providerId, long nativeId) {}

    @Override
    @Transactional(readOnly = true)
    public List<ActorProfile> accountActors(long accountId) {
        var links = new ArrayList<ActorKey>();
        for (var link : identities.findActiveLinksByAccountIds(List.of(accountId))) {
            if (link.providerTeamId().isEmpty()
                    && MIRROR_USER_KEY.matcher(link.providerUserKey()).matches()) {
                links.add(new ActorKey(link.providerId(), Long.parseLong(link.providerUserKey())));
            }
        }
        if (links.isEmpty()) return List.of();
        var actors = users
                .humanActors(
                        links.stream().map(ActorKey::providerId).collect(Collectors.toSet()),
                        links.stream().map(ActorKey::nativeId).collect(Collectors.toSet()))
                .stream()
                .collect(Collectors.toMap(
                        actor -> new ActorKey(actor.providerId(), Long.parseLong(actor.providerUserKey())),
                        Function.identity()));
        return links.stream().map(actors::get).filter(Objects::nonNull).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Map<Long, ActorProfile> actors(Collection<Long> actorIds) {
        return users.actors(actorIds);
    }
}
