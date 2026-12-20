package de.tum.cit.aet.hephaestus.integration.core.conformance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionService;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.CopyNotSentReason;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.FeedbackTarget;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.LineNoteWriter;
import de.tum.cit.aet.hephaestus.delivery.integration.core.spi.OnWorkPackage;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationState;
import de.tum.cit.aet.hephaestus.integration.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.integration.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.integration.scm.feedback.ScmFeedbackTargetResolver;
import de.tum.cit.aet.hephaestus.testconfig.TestEntities;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemVersion;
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
    default void shouldExplainAnUnreadableReviewedRevision() {
        var scenario = inlineScenario(ScmFeedbackFixtures.resolver());
        var target = scenario.target();
        var invalid = new FeedbackTarget(target.item(), target.integration(), new ItemVersion("invalid", "base"));
        var publication = scenario.publication();

        assertThat(scenario.writer().postPackage(invalid, publication, (ids, done) -> true))
                .isEqualTo(publication.notSent(CopyNotSentReason.REVIEWED_VERSION_UNREADABLE));
        assertThat(scenario.publishedNotes().getAsInt()).isZero();
    }

    @Test
    default void shouldExplainARefusedFenceBeforeCreationAndWhenRecoveringAPublishedPackage() {
        var scenario = inlineScenario(ScmFeedbackFixtures.resolver());
        var writer = scenario.writer();
        var target = scenario.target();
        var publication = scenario.publication();

        assertThat(writer.postPackage(target, publication, (ids, done) -> false))
                .isEqualTo(publication.notSent(CopyNotSentReason.FENCE_REFUSED));
        assertThat(scenario.publishedNotes().getAsInt()).isZero();
        assertThat(writer.postPackage(target, publication, (ids, done) -> true).receipts())
                .allMatch(CopyReceipt::acknowledged);
        int published = scenario.publishedNotes().getAsInt();
        assertThat(published).isPositive();
        assertThat(writer.postPackage(target, publication, (ids, done) -> false))
                .isEqualTo(publication.notSent(CopyNotSentReason.FENCE_REFUSED));
        assertThat(scenario.publishedNotes().getAsInt()).isEqualTo(published);
    }

    @Test
    default void shouldRecordAnUnexpectedFailureBeforeTheFenceWithoutProviderText() {
        var targets = mock(ScmFeedbackTargetResolver.class);
        var scenario = inlineScenario(targets);
        when(targets.subject(scenario.target(), kind())).thenThrow(new IllegalStateException("private text"));
        var publication = scenario.publication();

        assertThat(scenario.writer().postPackage(scenario.target(), publication, (ids, done) -> true))
                .isEqualTo(publication.notSent(CopyNotSentReason.PREPARATION_FAILED));
        assertThat(scenario.publishedNotes().getAsInt()).isZero();
    }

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
        assertThat(refused).isEqualTo(publication.notSent(CopyNotSentReason.TARGET_UNAVAILABLE));
        assertThat(scenario.publishedNotes().getAsInt()).isEqualTo(published);
    }

    private Connection active(long workspace, ConnectionConfig config, long id) {
        var connection = new Connection(TestEntities.workspace(workspace), kind(), "T1", config);
        ReflectionTestUtils.setField(connection, "id", id);
        ConnectionFixtures.reachState(connection, IntegrationState.ACTIVE);
        return connection;
    }
}
