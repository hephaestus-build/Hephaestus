package de.tum.cit.aet.hephaestus.context.evidence.submission.adapter;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PersonSourceScope;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourcePeople;
import de.tum.cit.aet.hephaestus.context.evidence.submission.capture.CapturedVersionFacts;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Attributes a board to each account that sent a version of it, so a restriction or an erasure of one of them withholds
 * the board and its reviews. {@link CapturedWorkPersonDataCatalog} exports and erases the rows.
 */
@Component
@RequiredArgsConstructor
class CapturedPersonSourceIdentityContributor implements SourcePeople.Indexed {
    private final CapturedVersionFacts captures;
    private final AccountIdentityQuery accounts;

    @Override
    public Map<ItemRef, Long> selectedSources(long workspaceId, List<ItemRef> items) {
        Map<ItemRef, Long> found = new LinkedHashMap<>();
        for (var item : items) {
            if (item.workspaceId() == workspaceId) captures.boardId(item).ifPresent(id -> found.put(item, id));
        }
        return found;
    }

    @Override
    public PersonSourceScope scope() {
        return PersonSourceScope.CAPTURED_WORK;
    }

    @Override
    public Set<String> itemKinds() {
        return Set.of(ItemKind.CAPTURED_BOARD);
    }

    @Override
    public List<Long> sourceIds(PersonScope person) {
        return List.of();
    }

    @Override
    public List<PersonIdentity> identitiesForSource(long workspaceId, String itemKind, long sourceId) {
        return Objects.requireNonNull(
                identitiesForSources(workspaceId, itemKind, List.of(sourceId)).get(sourceId));
    }

    @Override
    public Map<Long, List<PersonIdentity>> identitiesForSources(
            long workspaceId, String itemKind, Collection<Long> sourceIds) {
        var owners = accountsForSources(workspaceId, itemKind, sourceIds);
        var links = accounts.linksForAccounts(
                owners.values().stream().flatMap(Set::stream).collect(Collectors.toSet()));
        Map<Long, List<PersonIdentity>> identities = new LinkedHashMap<>();
        for (Long sourceId : sourceIds)
            identities.put(
                    sourceId,
                    owners.getOrDefault(sourceId, Set.of()).stream()
                            .flatMap(account -> links.getOrDefault(account, List.of()).stream())
                            .map(link ->
                                    PersonIdentity.of(link.serverId(), link.providerUserKey(), link.providerTeamId()))
                            .distinct()
                            .toList());
        return identities;
    }

    @Override
    public Map<Long, Set<Long>> accountsForSources(long workspaceId, String itemKind, Collection<Long> sourceIds) {
        if (!itemKinds().contains(itemKind)) throw new IllegalArgumentException("Unsupported captured work kind");
        return captures.ofWorks(workspaceId, sourceIds).stream()
                .filter(fact -> fact.kind().equals(itemKind))
                .collect(Collectors.groupingBy(
                        CapturedVersionFacts.Fact::workId,
                        Collectors.mapping(CapturedVersionFacts.Fact::accountId, Collectors.toSet())));
    }

    /** An erasure deletes the captured work with its owner, so none is left without its author. */
    @Override
    public Set<Long> sourcesOfErasedAuthors(long workspaceId, String itemKind, Collection<Long> sourceIds) {
        return Set.of();
    }
}
