package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator.Permission;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemReadRule;
import de.tum.cit.aet.hephaestus.work.spi.ItemReadRule.Monitor;
import de.tum.cit.aet.hephaestus.work.spi.ItemReadRule.Proof;
import de.tum.cit.aet.hephaestus.work.spi.PublicRepositoryVisibility;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryVisibilityConfirmations;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryVisibilityConfirmations.AvailableMonitor;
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

    private record MonitoredRepository(long id, AvailableMonitor selection, Monitor monitor) {
        long monitorId() {
            return selection.id();
        }
    }

    @Override
    public Optional<Grant> proof(long workspaceId, long connectionId, long repositoryId, long accountId) {
        if (accountId <= 0 || connectionId <= 0) return Optional.empty();
        var rows = monitored(workspaceId).stream()
                .filter(row -> row.id() == repositoryId && row.selection().connectionId() == connectionId)
                .toList();
        if (rows.size() != 1) return Optional.empty();
        var row = rows.getFirst();
        var monitor = row.monitor();
        var selection = row.selection();
        var proof = ItemReadRule.proof(monitor);
        var observed = switch (proof) {
            case PUBLIC -> selection.publicAt();
            case LISTED_READERS -> selection.readersAt();
            case STORED_COLLABORATORS -> monitor.listedAt();
            case NONE -> null;
        };
        if (observed == null || observed.isAfter(monitor.now()) || !observed.isAfter(monitor.oldest()))
            return Optional.empty();
        String reader = Long.toString(accountId);
        if (proof == Proof.PUBLIC) {
            if (!ScmItemSourceAccess.READS
                    .decide(new ItemReadRule.PublicRead(monitor))
                    .allowed()) return Optional.empty();
        } else {
            var linked = readers(Set.of(accountId)).stream()
                    .filter(r -> r.links().providerId() == monitor.providerId())
                    .findFirst()
                    .orElse(null);
            if (linked == null || linked.nativeIds().size() != 1) return Optional.empty();
            Set<MonitoredRepository> permitted = new HashSet<>();
            confirm(workspaceId, rows, linked, proof, permitted);
            if (!permitted.contains(row)) return Optional.empty();
            reader += "/" + linked.nativeIds().iterator().next();
        }
        var expiry = observed.plus(Duration.between(monitor.oldest(), monitor.now()));
        String key = ScmVersion.ofContentDigest(
                        Long.toString(workspaceId),
                        Long.toString(connectionId),
                        Long.toString(repositoryId),
                        Long.toString(selection.id()),
                        Long.toString(selection.generation()),
                        Long.toString(monitor.providerId()),
                        proof.name(),
                        observed.toString(),
                        reader)
                .value();
        return Optional.of(new Grant(expiry, key));
    }

    /** The accounts' users on one provider, by the provider's own user id. */
    private record Readers(ItemReadRule.Readers links, IdentityProviderType type, Set<Long> nativeIds) {}

    @Override
    public Set<Long> confirmedForAll(
            long workspaceId, Collection<Long> repositoryIds, Supplier<List<Long>> accountIds) {
        Set<Long> candidates = Set.copyOf(repositoryIds);
        return confirmed(
                        workspaceId,
                        monitored(workspaceId).stream()
                                .filter(repository -> candidates.contains(repository.id()))
                                .toList(),
                        accountIds)
                .stream()
                .map(MonitoredRepository::id)
                .collect(Collectors.toSet());
    }

    @Override
    public Set<Long> confirmedFor(long workspaceId, long accountId) {
        return confirmed(workspaceId, monitored(workspaceId), () -> List.of(accountId)).stream()
                .map(MonitoredRepository::id)
                .collect(Collectors.toSet());
    }

    @Override
    public Map<Long, Set<Long>> confirmedByConnection(long workspaceId, long accountId) {
        return confirmed(workspaceId, monitored(workspaceId), () -> List.of(accountId)).stream()
                .collect(Collectors.groupingBy(
                        row -> row.selection().connectionId(),
                        Collectors.mapping(MonitoredRepository::id, Collectors.toSet())));
    }

    @Override
    public Set<Long> confirmedMonitors(long workspaceId, long connectionId, Supplier<List<Long>> accountIds) {
        var rows = monitored(workspaceId).stream()
                .filter(row -> row.selection().connectionId() == connectionId)
                .toList();
        return confirmed(workspaceId, rows, accountIds).stream()
                .map(MonitoredRepository::monitorId)
                .collect(Collectors.toSet());
    }

    @Override
    public Set<Long> confirmedProviders(long workspaceId, long accountId) {
        return confirmed(workspaceId, monitored(workspaceId), () -> List.of(accountId)).stream()
                .map(row -> row.monitor().providerId())
                .collect(Collectors.toSet());
    }

    private List<MonitoredRepository> monitored(long workspaceId) {
        Map<Long, AvailableMonitor> available = confirmations.availableMonitors(workspaceId).stream()
                .collect(Collectors.toMap(AvailableMonitor::id, Function.identity()));
        Instant now = clock.instant();
        Instant oldest = now.minus(Duration.ofMillis(Math.round(visibility.maxAgeSeconds() * 1000)));
        List<MonitoredRepository> monitored = new ArrayList<>();
        for (RepositoryRepository.MonitoredRepositoryRow row : repositories.findMonitoredRepositories(workspaceId)) {
            AvailableMonitor monitor = available.get(row.getMonitorId());
            if (monitor == null || monitor.connectionId() != row.getConnectionId()) continue;
            var facts = new Monitor(
                    row.getProviderId(),
                    row.getPublicOnProvider(),
                    monitor.confirmedPublic(),
                    row.getPrivateOnProvider(),
                    row.getReadersListedAt(),
                    oldest,
                    now);
            monitored.add(new MonitoredRepository(row.getId(), monitor, facts));
        }
        return monitored;
    }

    private Set<MonitoredRepository> confirmed(
            long workspaceId, List<MonitoredRepository> monitored, Supplier<List<Long>> accountIds) {
        Set<MonitoredRepository> confirmed = new HashSet<>();
        List<MonitoredRepository> named = new ArrayList<>();
        for (var repository : monitored) {
            switch (ItemReadRule.proof(repository.monitor())) {
                case PUBLIC -> {
                    if (ScmItemSourceAccess.READS
                            .decide(new ItemReadRule.PublicRead(repository.monitor()))
                            .allowed()) confirmed.add(repository);
                }
                case LISTED_READERS, STORED_COLLABORATORS -> named.add(repository);
                case NONE -> {}
            }
        }
        if (!named.isEmpty()) {
            for (Readers reader : readers(Set.copyOf(accountIds.get()))) {
                confirm(workspaceId, named, reader, Proof.LISTED_READERS, confirmed);
                confirm(workspaceId, named, reader, Proof.STORED_COLLABORATORS, confirmed);
            }
        }
        return confirmed;
    }

    private void confirm(
            long workspaceId,
            List<MonitoredRepository> named,
            Readers reader,
            Proof proof,
            Set<MonitoredRepository> confirmed) {
        long provider = reader.links().providerId();
        var onProvider = named.stream()
                .filter(row -> row.monitor().providerId() == provider && ItemReadRule.proof(row.monitor()) == proof)
                .toList();
        if (onProvider.isEmpty()) return;
        // The workspace listing names monitors. The collaborator mirror names repositories.
        Set<Long> found = switch (proof) {
            case LISTED_READERS ->
                Set.copyOf(confirmations.listingEveryReader(
                        workspaceId,
                        provider,
                        onProvider.stream().map(MonitoredRepository::monitorId).collect(Collectors.toSet()),
                        reader.nativeIds()));
            case STORED_COLLABORATORS ->
                Set.copyOf(collaborators.findReadByAll(
                        onProvider.stream().map(MonitoredRepository::id).toList(),
                        provider,
                        reader.nativeIds(),
                        Permission.readingWork(reader.type()),
                        reader.nativeIds().size()));
            case PUBLIC, NONE -> throw new IllegalArgumentException("Expected a listing of readers");
        };
        for (var row : onProvider) {
            var facts = new ItemReadRule.NamedRead(
                    row.monitor(),
                    reader.links(),
                    proof,
                    found.contains(proof == Proof.LISTED_READERS ? row.monitorId() : row.id()));
            if (ScmItemSourceAccess.READS.decide(facts).allowed()) confirmed.add(row);
        }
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
                .forEach((account, links) ->
                        links.forEach(link -> ItemReadRule.nativeUser(link.providerTeamId(), link.providerUserKey())
                                .ifPresent(nativeId -> usersByProvider
                                        .computeIfAbsent(link.providerId(), _ -> new HashMap<>())
                                        .put(account, nativeId))));
        return usersByProvider.entrySet().stream()
                .filter(provider -> ItemReadRule.linkRefusal(
                                accounts, provider.getValue().keySet())
                        .isEmpty())
                .flatMap(provider -> providers.findById(provider.getKey()).stream()
                        .map(found -> new Readers(
                                new ItemReadRule.Readers(
                                        provider.getKey(),
                                        accounts,
                                        provider.getValue().keySet(),
                                        !Permission.readingWork(found.type()).isEmpty()),
                                found.type(),
                                Set.copyOf(provider.getValue().values()))))
                .filter(reader -> ItemReadRule.readerRefusal(reader.links()).isEmpty())
                .toList();
    }
}
