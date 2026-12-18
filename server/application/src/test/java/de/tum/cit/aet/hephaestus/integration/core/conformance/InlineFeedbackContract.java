package de.tum.cit.aet.hephaestus.integration.core.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.integration.core.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.core.spi.LineNoteWriter;
import de.tum.cit.aet.hephaestus.integration.core.spi.OnWorkPackage;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.feedback.ScmFeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import java.util.Objects;
import java.util.Optional;
import java.util.function.IntSupplier;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** Reuse the native provider scripts. Only the current connection may publish the reviewed package. */
public interface InlineFeedbackContract {
    IntegrationKind kind();

    record Scenario(
            LineNoteWriter writer,
            FeedbackTarget target,
            OnWorkPackage publication,
            String repository,
            String origin,
            ConnectionConfig config,
            IntSupplier publishedNotes) {}

    Scenario inlineScenario(ScmFeedbackTargetResolver targets);

    @Test
    default void shouldConfirmTheLineNoteAndRefuseTheSameTargetAfterReinstallation() {
        var connections = mock(ConnectionService.class);
        var repositories = mock(RepositoryRepository.class);
        var pulls = mock(PullRequestRepository.class);
        var scenario = inlineScenario(new ScmFeedbackTargetResolver(
                mock(ScmItemAccess.class),
                mock(IssueRepository.class),
                pulls,
                mock(PullRequestReviewRepository.class),
                repositories,
                connections));
        assertThat(scenario.writer().kind()).isEqualTo(kind());
        var item = scenario.target().item();
        long workspace = item.workspaceId();
        var target = new FeedbackTarget(
                item,
                new IntegrationRef(kind(), workspace, "T1", 11L),
                scenario.target().version());
        var repo = TestEntities.repository(23L, scenario.repository());
        repo.setProvider(new IdentityProvider(IdentityProviderType.from(kind()), scenario.origin()));
        long source = Objects.requireNonNull(item.sourceId());
        var pull = TestEntities.pullRequest(source, 42, "Change");
        pull.setRepository(repo);
        pull.setNativeId(42L);
        when(pulls.findByIdWithAuthorAndRepository(source)).thenReturn(Optional.of(pull));
        when(repositories.isMonitored(workspace, 23L)).thenReturn(true);
        var original = active(workspace, scenario.config(), 11L);
        when(connections.findActive(workspace, kind())).thenReturn(Optional.of(original));

        var publication = scenario.publication();
        assertThat(publication.notes()).anyMatch(note -> note.anchor().endLine() != null);
        var result = scenario.writer().postPackage(target, publication, (ids, done) -> true);
        assertThat(result.receipts())
                .allMatch(CopyReceipt::acknowledged)
                .extracting(CopyReceipt::copyId)
                .containsExactlyInAnyOrderElementsOf(publication.copyIds());
        int published = scenario.publishedNotes().getAsInt();
        assertThat(published).isPositive();

        var replacement = active(workspace, scenario.config(), 12L);
        when(connections.findActive(workspace, kind())).thenReturn(Optional.of(replacement));
        var refused = scenario.writer().postPackage(target, publication, (ids, done) -> {
            throw new AssertionError("A replacement connection reached the write fence");
        });
        assertThat(refused).isEqualTo(publication.notSent());
        assertThat(scenario.publishedNotes().getAsInt()).isEqualTo(published);
    }

    private Connection active(long workspace, ConnectionConfig config, long id) {
        var connection = new Connection(TestEntities.workspace(workspace), kind(), "T1", config);
        ReflectionTestUtils.setField(connection, "id", id);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        return connection;
    }
}
