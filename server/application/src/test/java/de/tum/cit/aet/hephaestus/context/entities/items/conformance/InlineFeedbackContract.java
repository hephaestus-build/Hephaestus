package de.tum.cit.aet.hephaestus.context.entities.items.conformance;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.token;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.withProviderAccountId;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Answers.CALLS_REAL_METHODS;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmCommentTargetResolver;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmFeedbackFixtures;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentBatch;
import de.tum.cit.aet.hephaestus.context.commands.spi.CommentTarget;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyNotSentReason;
import de.tum.cit.aet.hephaestus.context.commands.spi.CopyReceipt;
import de.tum.cit.aet.hephaestus.context.commands.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import java.sql.SQLTransientConnectionException;
import java.util.List;
import java.util.Optional;
import java.util.function.IntSupplier;
import org.junit.jupiter.api.Test;
import org.mockito.quality.Strictness;
import org.springframework.transaction.CannotCreateTransactionException;

/** Reuse the native provider scripts. Only the current connection may publish the reviewed package. */
public interface InlineFeedbackContract {
    IntegrationKind kind();

    record Scenario(
            InlineCommentWriter writer,
            CommentTarget target,
            CommentBatch publication,
            String repository,
            String origin,
            IntSupplier publishedNotes) {}

    Scenario inlineScenario(ScmCommentTargetResolver targets);

    @Test
    default void shouldExplainAnUnreadableReviewedRevision() {
        var scenario = inlineScenario(ScmFeedbackFixtures.resolver());
        var target = scenario.target();
        var place = target.reachable();
        var invalid = new CommentTarget(
                target.item(),
                target.integration(),
                new CommentTarget.Version("invalid", "base"),
                null,
                new CommentTarget.Place(place.serverUrl(), place.subject(), place.nativeId(), "base", null));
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
        var targets = mock(ScmCommentTargetResolver.class);
        var scenario = inlineScenario(targets);
        when(targets.subject(scenario.target(), kind())).thenThrow(new IllegalStateException("private text"));
        var publication = scenario.publication();

        assertThat(scenario.writer().postPackage(scenario.target(), publication, (ids, done) -> true))
                .isEqualTo(publication.notSent(CopyNotSentReason.PREPARATION_FAILED));
        assertThat(scenario.publishedNotes().getAsInt()).isZero();
    }

    @Test
    default void shouldPublishOnceWhenOurDatabaseDoesNotAnswerAtTheFirstFence() {
        var scenario = inlineScenario(ScmFeedbackFixtures.resolver());
        var publication = scenario.publication();
        var outage = new CannotCreateTransactionException("no connection", new SQLTransientConnectionException());

        assertThatThrownBy(() -> scenario.writer().postPackage(scenario.target(), publication, (ids, done) -> {
                    throw outage;
                }))
                .isSameAs(outage);
        assertThat(scenario.publishedNotes().getAsInt()).isZero();

        assertThat(scenario.writer()
                        .postPackage(scenario.target(), publication, (ids, done) -> true)
                        .receipts())
                .extracting(CopyReceipt::copyId)
                .containsExactlyInAnyOrderElementsOf(publication.copyIds());
        // GitLab posts the summary as one more note.
        assertThat(scenario.publishedNotes().getAsInt())
                .isBetween(publication.notes().size(), publication.copyIds().size());
    }

    @Test
    default void shouldConfirmTheLineNoteAndRefuseTheSameTargetAfterReinstallation() {
        var connections = mock(
                ActiveConnections.class,
                withSettings().defaultAnswer(CALLS_REAL_METHODS).strictness(Strictness.LENIENT));
        var scenario = inlineScenario(new ScmCommentTargetResolver(connections));
        assertThat(scenario.writer().kind()).isEqualTo(kind());
        var item = scenario.target().item();
        long workspace = item.workspaceId();
        var place = scenario.target().reachable();
        long connection = scenario.target().integration().connectionId();
        var target = new CommentTarget(
                item,
                new WorkspaceConnectionRef(kind(), workspace, "T1", connection),
                scenario.target().version(),
                null,
                new CommentTarget.Place(
                        scenario.origin(), place.subject(), place.nativeId(), place.base(), place.head()));
        var original = withProviderAccountId(token(kind(), connection, scenario.origin()), "T1");
        var peer = withProviderAccountId(token(kind(), 12L, scenario.origin()), "T2");
        when(connections.activeSources(workspace)).thenReturn(List.of(peer, original));
        when(connections.findActive(workspace, connection)).thenReturn(Optional.of(original));
        when(connections.findActive(workspace, 12L)).thenReturn(Optional.of(peer));

        var publication = scenario.publication();
        assertThat(publication.notes()).anyMatch(note -> note.anchor().endLine() != null);
        var result = scenario.writer().postPackage(target, publication, (ids, done) -> true);
        assertThat(result.receipts())
                .allMatch(CopyReceipt::acknowledged)
                .extracting(CopyReceipt::copyId)
                .containsExactlyInAnyOrderElementsOf(publication.copyIds());
        int published = scenario.publishedNotes().getAsInt();
        assertThat(published).isPositive();

        when(connections.findActive(workspace, connection)).thenReturn(Optional.empty());
        when(connections.activeSources(workspace)).thenReturn(List.of(peer));
        var refused = scenario.writer().postPackage(target, publication, (ids, done) -> {
            throw new AssertionError("A replacement connection reached the write fence");
        });
        assertThat(refused).isEqualTo(publication.notSent(CopyNotSentReason.TARGET_UNAVAILABLE));
        assertThat(scenario.publishedNotes().getAsInt()).isEqualTo(published);
    }
}
