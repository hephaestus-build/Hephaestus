package de.tum.cit.aet.hephaestus.work.outline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.outline.identity.OutlinePersonSubjects;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.springframework.beans.factory.ObjectProvider;

class OutlinePersonSourceIdentityContributorTest extends BaseUnitTest {
    @Mock
    private ObjectProvider<OutlineDocumentPermission> permission;

    @Mock
    private IdentityProviderLookup providers;

    @Mock
    private OutlinePersonSubjects subjects;

    @Test
    void sourceInventoryDoesNotInitializeItsOwnSuppressionDependency() {
        var documents = mock(OutlineDocumentRepository.class);
        var identity = new PersonIdentity(31L, "creator", "team-a");
        var contributor = new OutlinePersonSourceIdentityContributor(documents, providers, subjects, permission);
        var scope = new PersonScope(null, List.of(identity), List.of(), List.of(), List.of(), List.of(), List.of());
        when(subjects.of(scope))
                .thenReturn(List.of(
                        new OutlinePersonSubjects.At(7L, 21L, "https://wiki.example.com", "team-a", "creator"),
                        new OutlinePersonSubjects.At(8L, 22L, "https://wiki.example.com", "team-a", "creator")));
        when(documents.findIdsOfPerson(7L, 21L, "creator")).thenReturn(List.of(19L));
        when(documents.findIdsOfPerson(8L, 22L, "creator")).thenReturn(List.of(12L));

        assertThat(contributor.itemKinds()).containsExactly("docs.document");
        assertThat(contributor.sourceIds(scope)).containsExactly(12L, 19L);
        verifyNoInteractions(permission);
    }

    @Test
    void exactAttributionRequiresTheRealPermissionReaderAfterInitialization() {
        var documents = mock(OutlineDocumentRepository.class);
        var reader = mock(OutlineDocumentPermission.class);
        var identity = new PersonIdentity(31L, "creator", "team-a");
        when(permission.getObject()).thenReturn(reader);
        when(reader.identities(7L, 19L)).thenReturn(List.of(identity));
        var contributor = new OutlinePersonSourceIdentityContributor(documents, providers, subjects, permission);

        assertThat(contributor.identitiesForSource(7L, "docs.document", 19L)).containsExactly(identity);
        verify(permission).getObject();
        verifyNoInteractions(documents);
    }
}
