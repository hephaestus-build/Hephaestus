package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import java.time.Clock;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

class ScmRepositorySnapshotTest extends BaseUnitTest {
    @ParameterizedTest
    @CsvSource({"4,1,GITHUB", "1,2,GITHUB", "1,1,GITLAB"})
    void shouldRejectALabelFromAnotherConnection(long workspace, long connection, IntegrationKind kind) {
        var items = ScmLabelFixtures.items();
        var ref = new ItemRef(1, 2, ScmItemEvents.REPOSITORY, 3L, null, null, 1L, "GITHUB");
        var other = new WorkspaceConnectionRef(kind, workspace, null, connection);
        assertThatThrownBy(() -> items.label(ref, other, null, "owner/repository", null, null))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        error -> assertThat(error.code()).isEqualTo(ItemCaptureCode.ITEM_NOT_VISIBLE));
    }

    @ParameterizedTest
    @ValueSource(strings = {"main", "release/1.0"})
    void shouldExposeTheActualDefaultBranchAlongsideThePinnedCommit(String branch) {
        var access = mock(ScmRepositoryAccess.class);
        var tree = mock(ScmGitTree.class);
        var ref = new ItemRef(1, 2, ScmItemEvents.REPOSITORY, 3L, null, null, 1L, "GITHUB");
        var repository = new Repository();
        repository.setId(3L);
        repository.setDefaultBranch(branch);
        repository.setNameWithOwner("owner/repository");
        var key = new RepositoryKey(1, 3);
        var items = ScmLabelFixtures.items(ref);
        when(access.require(3L)).thenReturn(repository);
        when(access.authorize(1, 1L, repository))
                .thenReturn(new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1, null, 1L));
        var remote = new ScmRepositoryAccess.Remote(
                key, "https://scm.example/owner/repository.git", IntegrationKind.GITHUB, 1L);
        when(access.remote(ref)).thenReturn(remote);
        when(access.remote(1, 1L, repository)).thenReturn(remote);
        when(tree.resolve(key, "refs/heads/" + branch)).thenReturn("a".repeat(40));
        when(tree.inventory(key, "a".repeat(40))).thenReturn(List.of());
        var service = new ScmItemService(
                mock(PersonDataCopyRecorder.class),
                items,
                access,
                mock(ScmWorkLookup.class),
                mock(IssueEvidenceVersion.class),
                tree,
                mock(ScmFileVersions.class),
                new ObjectMapper(),
                mock(ScmWorkCapture.class),
                mock(ScmRetainedOccasionEvidence.class),
                new ScmItemTransactions(),
                Clock.systemUTC());
        var snapshot = service.pin(ref, null);
        assertThat(snapshot.label().integration()).isEqualTo(IntegrationKind.GITHUB);
        assertThat(snapshot.state()).containsEntry("defaultBranch", branch);
        assertThat(snapshot.version().value()).isEqualTo("a".repeat(40));
    }
}
