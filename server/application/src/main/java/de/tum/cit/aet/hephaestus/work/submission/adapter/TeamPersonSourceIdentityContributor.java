package de.tum.cit.aet.hephaestus.work.submission.adapter;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceScope;
import de.tum.cit.aet.hephaestus.work.spi.SourcePeople;
import de.tum.cit.aet.hephaestus.work.submission.TeamItemVersionRepository;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Attributes a team item to every account that submitted a version of that item. The source ID is {@code team_item.id}.
 * An ended version still names its submitter. A version whose erasure cleared {@code submitted_by} names no one.
 *
 * <p>The owner supplies each account and all its identity links, including disabled links and OIDC links. A source is
 * then withheld even if the account has no identity link.
 *
 * <p>A person's scope selects no team item. The work stays with the team after an erasure.
 * {@link TeamSubmissionPersonDataCatalog} exports and erases the person's data from the versions.
 *
 * <p>The owner runs in every runtime role because stored items can outlive a snapshot indexer.
 * {@code TeamPersonSourceIdentityIntegrationTest} checks that every kind an indexer reads has one owner.
 */
@Component
@RequiredArgsConstructor
public class TeamPersonSourceIdentityContributor implements SourcePeople {

    private static final Set<String> KINDS = Set.of("team.board", "team.model");

    private final TeamItemVersionRepository versions;
    private final AccountIdentityQuery accounts;

    @Override
    public PersonSourceScope scope() {
        return PersonSourceScope.TEAM_ITEMS;
    }

    @Override
    public Set<String> itemKinds() {
        return KINDS;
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

    /** The submitters of all {@code sourceIds} in one query, and their identities, disabled links too, in one more. */
    @Override
    public Map<Long, List<PersonIdentity>> identitiesForSources(
            long workspaceId, String itemKind, Collection<Long> sourceIds) {
        requireKind(itemKind);
        Map<Long, Set<PersonIdentity>> people = new LinkedHashMap<>();
        sourceIds.forEach(id -> people.put(id, new LinkedHashSet<>()));
        if (!people.isEmpty()) {
            var submitters = versions.findSubmitters(workspaceId, itemKind, people.keySet());
            var links = accounts.linksForAccounts(submitters.stream()
                    .map(TeamItemVersionRepository.Submitter::getAccountId)
                    .collect(Collectors.toSet()));
            for (var submitter : submitters) {
                var named = Objects.requireNonNull(people.get(submitter.getItemId()));
                for (var link : links.getOrDefault(submitter.getAccountId(), List.of()))
                    named.add(PersonIdentity.of(link.providerId(), link.providerUserKey(), link.providerTeamId()));
            }
        }
        Map<Long, List<PersonIdentity>> identities = new LinkedHashMap<>();
        people.forEach((id, named) -> identities.put(id, List.copyOf(named)));
        return identities;
    }

    /** The accounts that submitted a version of each of {@code sourceIds}, from the same query as their identities. */
    @Override
    public Map<Long, Set<Long>> accountsForSources(long workspaceId, String itemKind, Collection<Long> sourceIds) {
        requireKind(itemKind);
        if (sourceIds.isEmpty()) return Map.of();
        return versions.findSubmitters(workspaceId, itemKind, Set.copyOf(sourceIds)).stream()
                .collect(Collectors.groupingBy(
                        TeamItemVersionRepository.Submitter::getItemId,
                        Collectors.mapping(TeamItemVersionRepository.Submitter::getAccountId, Collectors.toSet())));
    }

    /** An erasure takes the submitter off the version, and the work stays with the team. */
    @Override
    public Set<Long> sourcesOfErasedAuthors(long workspaceId, String itemKind, Collection<Long> sourceIds) {
        return Set.of();
    }

    private static void requireKind(String itemKind) {
        if (!KINDS.contains(itemKind)) throw new IllegalArgumentException("Unsupported team item kind");
    }
}
