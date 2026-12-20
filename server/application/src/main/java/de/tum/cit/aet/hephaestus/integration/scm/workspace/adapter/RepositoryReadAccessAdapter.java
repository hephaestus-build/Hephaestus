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
import java.util.stream.Stream;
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
     * @param proof what can name its readers
     */
    private record MonitoredRepository(long id, long monitorId, long providerId, Proof proof) {}

    private enum Proof {
        /** The monitor confirmed it public, so everyone reads it. */
        PUBLIC,
        /**
         * It is private, so the workspace's own listing of its readers names them all, also a person who reads it
         * through an invited group and whom the mirror does not store.
         */
        LISTED_READERS,
        /**
         * Its last collaborator listing completed within the bound. An internal repository has more readers than a
         * listing can name, but each stored collaborator is one of them.
         */
        STORED_COLLABORATORS,
        /** Stored collaborators may be stale, so they prove nothing about who reads it. */
        NONE
    }

    /** The accounts' users on one provider, by the provider's own user id. */
    private record Readers(long providerId, IdentityProviderType type, Set<Long> nativeIds) {}

    @Override
    public Set<Long> confirmedForAll(
            long workspaceId, Collection<Long> repositoryIds, Supplier<List<Long>> accountIds) {
        Set<Long> candidates = Set.copyOf(repositoryIds);
        return confirmed(
                workspaceId,
                monitored(workspaceId).stream()
                        .filter(repository -> candidates.contains(repository.id()))
                        .toList(),
                accountIds);
    }

    @Override
    public Set<Long> confirmedFor(long workspaceId, long accountId) {
        return confirmed(workspaceId, monitored(workspaceId), () -> List.of(accountId));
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
                    row.getId(), monitor.id(), row.getProviderId(), proof(row, monitor, oldest, now)));
        }
        return monitored;
    }

    private static Proof proof(
            RepositoryRepository.MonitoredRepositoryRow row, AvailableMonitor monitor, Instant oldest, Instant now) {
        if (row.getPublicOnProvider() && monitor.confirmedPublic()) return Proof.PUBLIC;
        if (row.getPrivateOnProvider()) return Proof.LISTED_READERS;
        return within(row.getReadersListedAt(), oldest, now) ? Proof.STORED_COLLABORATORS : Proof.NONE;
    }

    private static boolean within(@Nullable Instant listedAt, Instant oldest, Instant now) {
        return listedAt != null && listedAt.isAfter(oldest) && !listedAt.isAfter(now);
    }

    private Set<Long> confirmed(
            long workspaceId, List<MonitoredRepository> monitored, Supplier<List<Long>> accountIds) {
        Set<Long> confirmed = monitored.stream()
                .filter(repository -> repository.proof() == Proof.PUBLIC)
                .map(MonitoredRepository::id)
                .collect(Collectors.toCollection(HashSet::new));
        List<MonitoredRepository> named = monitored.stream()
                .filter(repository ->
                        repository.proof() == Proof.LISTED_READERS || repository.proof() == Proof.STORED_COLLABORATORS)
                .toList();
        if (!named.isEmpty()) {
            for (Readers reader : readers(Set.copyOf(accountIds.get()))) {
                confirmed.addAll(listingAll(workspaceId, named, reader));
                confirmed.addAll(collaboratingAll(named, reader));
            }
        }
        return confirmed;
    }

    /** The private repositories whose current listing of readers names all of them. */
    private Collection<Long> listingAll(long workspaceId, List<MonitoredRepository> named, Readers readers) {
        Map<Long, Long> idsByMonitor = on(named, readers, Proof.LISTED_READERS)
                .collect(Collectors.toMap(MonitoredRepository::monitorId, MonitoredRepository::id));
        if (idsByMonitor.isEmpty()) return List.of();
        return confirmations
                .listingEveryReader(workspaceId, readers.providerId(), idsByMonitor.keySet(), readers.nativeIds())
                .stream()
                .map(idsByMonitor::get)
                .toList();
    }

    /** The other repositories where all of them collaborate with a role that reads the work. */
    private Collection<Long> collaboratingAll(List<MonitoredRepository> named, Readers readers) {
        List<Long> repositoryIds = on(named, readers, Proof.STORED_COLLABORATORS)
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

    private static Stream<MonitoredRepository> on(List<MonitoredRepository> named, Readers readers, Proof proof) {
        return named.stream()
                .filter(repository -> repository.providerId() == readers.providerId() && repository.proof() == proof);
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
