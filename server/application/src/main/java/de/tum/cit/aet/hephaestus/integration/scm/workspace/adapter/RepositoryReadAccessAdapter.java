package de.tum.cit.aet.hephaestus.integration.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.core.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.collaborator.RepositoryCollaborator.Permission;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.integration.scm.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.workspaces.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryVisibilityConfirmations;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryVisibilityConfirmations.AvailableMonitor;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@RequiredArgsConstructor
@Transactional(readOnly = true)
class RepositoryReadAccessAdapter implements RepositoryReadAccess {
    private final RepositoryRepository repositories;
    private final RepositoryVisibilityConfirmations confirmations;
    private final PublicRepositoryVisibility visibility;
    private final RepositoryCollaboratorRepository collaborators;
    private final AccountIdentityQuery identities;
    private final IdentityProviderLookup providers;
    private final Clock clock;

    /**
     * A repository that an available monitor of the workspace covers.
     *
     * @param readersListed its last collaborator listing completed within the bound; stored collaborators of any other
     *     repository may be stale, so they prove nothing about who reads it
     */
    private record MonitoredRepository(long id, long providerId, boolean confirmedPublic, boolean readersListed) {}

    /** The accounts' users on one provider, by the provider's own user id. */
    private record Readers(long providerId, IdentityProviderType type, Set<Long> nativeIds) {}

    @Override
    public Set<Long> confirmedForAll(
            long workspaceId, Collection<Long> repositoryIds, Supplier<List<Long>> accountIds) {
        Set<Long> candidates = Set.copyOf(repositoryIds);
        return confirmed(
                monitored(workspaceId).stream()
                        .filter(repository -> candidates.contains(repository.id()))
                        .toList(),
                accountIds);
    }

    @Override
    public Set<Long> confirmedFor(long workspaceId, long accountId) {
        return confirmed(monitored(workspaceId), () -> List.of(accountId));
    }

    private List<MonitoredRepository> monitored(long workspaceId) {
        Map<Long, AvailableMonitor> available = confirmations.availableMonitors(workspaceId).stream()
                .collect(Collectors.toMap(AvailableMonitor::nativeId, Function.identity()));
        Instant now = clock.instant();
        Instant oldest = now.minus(Duration.ofMillis(Math.round(visibility.maxAgeSeconds() * 1000)));
        List<MonitoredRepository> monitored = new ArrayList<>();
        for (RepositoryRepository.MonitoredRepositoryRow row : repositories.findMonitoredReaders(workspaceId)) {
            AvailableMonitor monitor = available.get(row.getNativeId());
            if (monitor == null) continue;
            monitored.add(new MonitoredRepository(
                    row.getId(),
                    row.getProviderId(),
                    row.getPublicOnProvider() && monitor.confirmedPublic(),
                    within(row.getReadersListedAt(), oldest, now)));
        }
        return monitored;
    }

    private static boolean within(@Nullable Instant listedAt, Instant oldest, Instant now) {
        return listedAt != null && listedAt.isAfter(oldest) && !listedAt.isAfter(now);
    }

    private Set<Long> confirmed(List<MonitoredRepository> monitored, Supplier<List<Long>> accountIds) {
        Set<Long> confirmed = monitored.stream()
                .filter(MonitoredRepository::confirmedPublic)
                .map(MonitoredRepository::id)
                .collect(Collectors.toCollection(HashSet::new));
        List<MonitoredRepository> listed = monitored.stream()
                .filter(repository -> repository.readersListed() && !repository.confirmedPublic())
                .toList();
        if (!listed.isEmpty()) {
            readers(Set.copyOf(accountIds.get())).forEach(reader -> confirmed.addAll(readByAll(listed, reader)));
        }
        return confirmed;
    }

    private Collection<Long> readByAll(List<MonitoredRepository> listed, Readers readers) {
        List<Long> repositoryIds = listed.stream()
                .filter(repository -> repository.providerId() == readers.providerId())
                .map(MonitoredRepository::id)
                .toList();
        if (repositoryIds.isEmpty()) return List.of();
        return collaborators.findReadByAll(
                repositoryIds,
                readers.providerId(),
                readers.nativeIds(),
                Permission.readingWork(readers.type()),
                readers.nativeIds().size());
    }

    /**
     * Each provider to which every account has an enabled link, with the users that they link. An account has at most one
     * enabled link to a git provider ({@code uk_identity_account_provider}), so no second user can be missing here.
     */
    private List<Readers> readers(Set<Long> accounts) {
        if (accounts.isEmpty()) return List.of();
        Map<Long, Map<Long, Long>> usersByProvider = new HashMap<>();
        identities
                .activeLinksForAccounts(accounts)
                .forEach((account, links) -> links.stream()
                        .filter(link -> link.teamKey().isEmpty())
                        .forEach(link -> nativeId(link.providerUserKey())
                                .ifPresent(nativeId -> usersByProvider
                                        .computeIfAbsent(link.providerId(), _ -> new HashMap<>())
                                        .put(account, nativeId))));
        return usersByProvider.entrySet().stream()
                .filter(provider -> provider.getValue().keySet().containsAll(accounts))
                .flatMap(provider -> providers.findById(provider.getKey()).stream()
                        .map(found -> new Readers(
                                provider.getKey(),
                                found.type(),
                                Set.copyOf(provider.getValue().values()))))
                .filter(reader -> !Permission.readingWork(reader.type()).isEmpty())
                .toList();
    }

    /** A git provider keys its users by a numeric id; any other key names no collaborator. */
    private static Optional<Long> nativeId(String providerUserKey) {
        try {
            return Optional.of(Long.parseLong(providerUserKey));
        } catch (NumberFormatException _) {
            return Optional.empty();
        }
    }
}
