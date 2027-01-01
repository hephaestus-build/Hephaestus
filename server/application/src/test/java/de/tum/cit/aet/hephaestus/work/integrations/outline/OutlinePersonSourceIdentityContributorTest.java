package de.tum.cit.aet.hephaestus.work.integrations.outline;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.outline.documentation.OutlineDocumentPermission;
import de.tum.cit.aet.hephaestus.work.integrations.outline.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.work.integrations.outline.identity.OutlinePersonSubjects;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class OutlinePersonSourceIdentityContributorTest extends BaseUnitTest {
    @Mock
    private OutlineDocumentPermission permission;

    @Mock
    private OwnerScope owners;

    @Mock
    private OutlinePersonSubjects subjects;

    @Test
    void shouldSelectThePersonsDocumentsOfEveryWorkspaceInIdOrder() {
        var documents = mock(OutlineDocumentRepository.class);
        var identity = new PersonIdentity(31L, "creator", "team-a");
        var contributor = new OutlinePersonSourceIdentityContributor(documents, owners, subjects, permission);
        var scope = new PersonScope(null, List.of(identity), List.of(), List.of(), List.of(), List.of(), List.of());
        doAnswer(call -> {
                    call.getArgument(1, Runnable.class).run();
                    return null;
                })
                .when(owners)
                .inWorkspaceJob(anyLong(), any(Runnable.class));
        when(subjects.of(scope))
                .thenReturn(List.of(
                        new OutlinePersonSubjects.At(7L, 21L, "creator"),
                        new OutlinePersonSubjects.At(8L, 22L, "creator")));
        when(documents.findIdsOfPerson(7L, 21L, "creator")).thenReturn(List.of(19L));
        when(documents.findIdsOfPerson(8L, 22L, "creator")).thenReturn(List.of(12L));

        assertThat(contributor.itemKinds()).containsExactly("outline.document");
        assertThat(contributor.sourceIds(scope)).containsExactly(12L, 19L);
    }

    @Test
    void shouldNameThePeopleThatThePermissionReaderFindsOnTheDocument() {
        var documents = mock(OutlineDocumentRepository.class);
        var identity = new PersonIdentity(31L, "creator", "team-a");
        when(permission.identities(7L, 19L)).thenReturn(List.of(identity));
        var contributor = new OutlinePersonSourceIdentityContributor(documents, owners, subjects, permission);

        assertThat(contributor.identitiesForSource(7L, "outline.document", 19L)).containsExactly(identity);
    }
}
