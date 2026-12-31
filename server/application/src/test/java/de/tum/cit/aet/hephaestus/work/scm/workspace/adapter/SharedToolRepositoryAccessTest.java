package de.tum.cit.aet.hephaestus.work.scm.workspace.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaborator.Permission;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.collaborator.RepositoryCollaboratorRepository;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SharedToolRepositoryAccessTest extends BaseUnitTest {

    /** A role that the sync could not read proves neither that the account reads the repository nor that it does not. */
    @Test
    void shouldKnowNothingWhenTheListingNamesTheAccountWithAnUnknownRole() {
        RepositoryCollaboratorRepository collaborators = mock();
        when(collaborators.findReadByAll(any(), eq(7L), any(), any(), anyLong()))
                .thenAnswer(call ->
                        call.<Set<Permission>>getArgument(3).contains(Permission.UNKNOWN) ? List.of(5L) : List.of());
        var tool = new SharedToolRepositoryAccess(mock(), mock(), collaborators, mock(), mock());

        assertThat(tool.readByEveryCollaborator(List.of(5L), 7L, IdentityProviderType.GITHUB, Set.of(101L)))
                .isEmpty();
    }
}
