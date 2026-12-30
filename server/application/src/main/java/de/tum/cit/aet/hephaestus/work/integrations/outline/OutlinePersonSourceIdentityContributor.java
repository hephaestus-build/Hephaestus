package de.tum.cit.aet.hephaestus.work.integrations.outline;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OutlinePersonCopyScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.identity.OutlinePersonSubjects;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.PersonSourceScope;
import de.tum.cit.aet.hephaestus.work.spi.SourcePeople;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class OutlinePersonSourceIdentityContributor implements SourcePeople.Documents, OutlinePersonCopyScope {
    private final OutlineDocumentRepository repository;
    private final IdentityProviderLookup providers;
    private final OutlinePersonSubjects subjects;
    private final OutlineDocumentPermission permission;

    @Override
    public String tool() {
        return IntegrationKind.OUTLINE.name();
    }

    @Override
    public boolean owns(ItemRef item) {
        Long id = item.sourceId();
        Long connection = item.connectionId();
        return id != null
                && connection != null
                && tool().equals(item.sourceTool())
                && repository
                        .findAccess(item.workspaceId(), id)
                        .filter(row -> row.workspaceId() == item.workspaceId()
                                && row.id() == id
                                && row.connectionId() == connection)
                        .isPresent();
    }

    @Override
    public PersonSourceScope scope() {
        return PersonSourceScope.DOCUMENTS;
    }

    @Override
    public Set<String> itemKinds() {
        return Set.of(DocumentEvents.DOCUMENT.value());
    }

    @Override
    public List<Long> sourceIds(PersonScope person) {
        return matchingDocuments(person).stream()
                .map(PersonDocument::id)
                .distinct()
                .sorted()
                .toList();
    }

    @Override
    public Selection selectSources(PersonScope person) {
        var rows = matchingDocuments(person);
        Set<Long> frozen = Set.copyOf(person.outlineDocumentIds());
        boolean complete = rows.stream().allMatch(row -> frozen.contains(row.id()));
        var sourcesByWorkspace = rows.stream()
                .filter(row -> frozen.contains(row.id()))
                .collect(Collectors.groupingBy(
                        row -> row.at().workspaceId(),
                        Collectors.collectingAndThen(
                                Collectors.mapping(
                                        row -> new Source(
                                                row.at().origin(), row.at().team()),
                                        Collectors.toSet()),
                                sources -> sources.stream()
                                        .sorted(Comparator.comparing(Source::origin)
                                                .thenComparing(Source::team))
                                        .toList())));
        return new Selection(sourcesByWorkspace, complete);
    }

    @Override
    public List<Source> identitySources(PersonScope person) {
        return person.identities().stream()
                .flatMap(identity ->
                        subjects.origin(identity).map(origin -> new Source(origin, identity.providerTeamId())).stream())
                .distinct()
                .sorted(Comparator.comparing(Source::origin).thenComparing(Source::team))
                .toList();
    }

    private record PersonDocument(long id, OutlinePersonSubjects.At at) {}

    private List<PersonDocument> matchingDocuments(PersonScope person) {
        return subjects.of(person).stream()
                .flatMap(at -> repository.findIdsOfPerson(at.workspaceId(), at.connectionId(), at.subject()).stream()
                        .map(id -> new PersonDocument(id, at)))
                .toList();
    }

    @Override
    public boolean onlyOutline(PersonScope person) {
        return !person.identities().isEmpty()
                && person.identities().stream()
                        .allMatch(identity -> providers
                                .findById(identity.providerId())
                                .filter(provider -> provider.type() == IdentityProviderType.OUTLINE)
                                .isPresent());
    }

    @Override
    public List<PersonIdentity> identitiesForSource(long workspaceId, String itemKind, long sourceId) {
        return permission.identities(workspaceId, sourceId);
    }

    /** A document names people only by their Outline identity. */
    @Override
    public Map<Long, Set<Long>> accountsForSources(long workspaceId, String itemKind, Collection<Long> sourceIds) {
        return Map.of();
    }

    /** An erasure takes the person off the document, and the document stays with the team. */
    @Override
    public Set<Long> sourcesOfErasedAuthors(long workspaceId, String itemKind, Collection<Long> sourceIds) {
        return Set.of();
    }
}
