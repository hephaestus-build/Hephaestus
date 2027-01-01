package de.tum.cit.aet.hephaestus.work.integrations.outline;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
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
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

@Component
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
public class OutlinePersonSourceIdentityContributor implements SourcePeople.Documents {
    private final OutlineDocumentRepository repository;
    private final OwnerScope owners;
    private final OutlinePersonSubjects subjects;
    private final OutlineDocumentPermission permission;

    @Override
    public String tool() {
        return IntegrationKind.OUTLINE.name();
    }

    @Override
    public Optional<Long> documentId(ItemRef item) {
        return Optional.ofNullable(repository.mirrorId(item));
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
        var ids = new TreeSet<Long>();
        for (var at : subjects.of(person)) {
            owners.inWorkspaceJob(
                    at.workspaceId(),
                    () -> ids.addAll(repository.findIdsOfPerson(at.workspaceId(), at.connectionId(), at.subject())));
        }
        return List.copyOf(ids);
    }

    @Override
    public List<PersonIdentity> identitiesForSource(long workspaceId, String itemKind, long documentId) {
        return permission.identities(workspaceId, documentId);
    }

    /** A document names people only by their Outline identity. */
    @Override
    public Map<Long, Set<Long>> accountsForSources(long workspaceId, String itemKind, Collection<Long> documentIds) {
        return Map.of();
    }

    /** An erasure takes the person off the document, and the document stays with the team. */
    @Override
    public Set<Long> sourcesOfErasedAuthors(long workspaceId, String itemKind, Collection<Long> documentIds) {
        return Set.of();
    }
}
