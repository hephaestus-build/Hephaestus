package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.auth.AccountPurger;
import de.tum.cit.aet.hephaestus.context.commands.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.FeedbackReadbackFixtures;
import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmCommentTargetResolver;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendAction;
import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackSendState;
import de.tum.cit.aet.hephaestus.context.commands.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.context.integrations.github.commands.feedback.GitHubCorrectionTestFixture;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubCalls;
import de.tum.cit.aet.hephaestus.mentoring.privacy.adapter.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.privacy.checks.CheckRetentionService;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Tag("integration")
class EarlierEditIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    CheckRetentionService retentionService;

    @Autowired
    PracticesPersonDataCatalog personData;

    private final GitHubCalls gitHub = mock(GitHubCalls.class);
    private final ScmCommentTargetResolver places = mock(ScmCommentTargetResolver.class);

    @Override
    protected List<InlineCommentWriter> earlierCommentReaders() {
        return List.of(GitHubCorrectionTestFixture.lineNoteWriter(gitHub, places));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldCheckOnlyTheEditedLineNoteAndQueueTheStoredWithdrawal(boolean hasEditMarker) {
        prepare(true);
        sender.send(workspace.getId(), feedbackId);
        var original = children().stream()
                .filter(copy -> copy.getKind() == FeedbackCopyKind.LINE_NOTE)
                .findFirst()
                .orElseThrow();
        var owner = PostgreSQLTestContainer.ownerJdbc();
        owner.update("UPDATE comment_placement SET thread_ref='PRRT_1' WHERE copy_id=?", original.getId());
        var previous = feedbackId;
        createReviewOn(itemId);
        var check = negativeCheck();
        var edit = EarlierEdits.store(context, previous, reviewId, "Earlier edit", check, check);
        var edited = copies.findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspace.getId(), edit).stream()
                .filter(copy -> copy.getKind() == FeedbackCopyKind.LINE_NOTE)
                .findFirst()
                .orElseThrow();
        String marker = DeliveryKeys.workMarker("a".repeat(40), 2, "work:v1:" + "b".repeat(40), "line-1");
        owner.update("UPDATE comment_placement SET write_marker=? WHERE copy_id=?", marker, edited.getId());
        owner.update("""
                UPDATE comment_placement SET state='WRITE_STARTED', seen='UNKNOWN', write_started_at=now(),
                    edited_ref=?, readback='UNKNOWN' WHERE copy_id=?
                """, original.getExternalRef(), edited.getId());
        jdbc.update("""
                UPDATE feedback SET state='UNCONFIRMED', stop_reason='DELIVERY_UNCONFIRMED'
                WHERE workspace_id=? AND id=?
                """, workspace.getId(), edit);
        jdbc.update("""
                INSERT INTO feedback_decision (id,workspace_id,feedback_id,action,note,decided_at)
                VALUES (gen_random_uuid(),?,?,'WITHDRAW','Withdraw',now())
                """, workspace.getId(), edit);

        var data = new JsonMapper().createObjectNode();
        data.putObject("repository").putObject("pullRequest").put("id", "PR_3");
        var node = data.putObject("node")
                .put("__typename", "PullRequestReviewComment")
                .put("id", original.getExternalRef())
                .put("viewerDidAuthor", true)
                .put("body", "Provider note\n" + (hasEditMarker ? marker : original.getWriteMarker()));
        node.putObject("pullRequest").put("id", "PR_3");
        var access = mock(GitHubCalls.Access.class);
        when(places.subject(any(), any())).thenReturn("acme/widgets#3");
        when(gitHub.ofWorkspace(workspace.getId(), target.integration().connectionId()))
                .thenReturn(access);
        when(access.graphQl(any())).thenReturn(FeedbackReadbackFixtures.client("github", data));

        store.recheck(workspace.getId(), edit, developerId);
        newSender().send(workspace.getId(), edit);

        var checked = copies.findById(edited.getId()).orElseThrow();
        var latest = context.getBean(FeedbackSendQueue.class)
                .current(workspace.getId(), edit)
                .orElseThrow();
        if (hasEditMarker) {
            assertThat(checked.getState()).isEqualTo(FeedbackCopyState.POSTED);
            assertThat(checked.getExternalRef()).isEqualTo(original.getExternalRef());
            assertThat(latest.getAction()).isEqualTo(FeedbackSendAction.RETRACT);
        } else {
            assertThat(checked.getState()).isEqualTo(FeedbackCopyState.WRITE_STARTED);
            assertThat(checked.getExternalRef()).isNull();
            assertThat(latest.getAction()).isEqualTo(FeedbackSendAction.POST);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldFindTheAddressOfAnEarlierEditAfterItsPredecessorIsGone(boolean confirmed) {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        var original = children().getFirst();
        var originalFeedback = feedbackId;
        String url = Objects.requireNonNull(original.getExternalUrl());
        createReviewOn(itemId);
        var check = negativeCheck();
        UUID edit = EarlierEdits.store(context, originalFeedback, reviewId, "Earlier edit", check, check);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        """
                UPDATE comment_placement SET state=?, seen=?,
                  external_ref=?, external_url=?, edited_ref=?, edited_url=?, write_started_at=now(),
                  posted_at=CASE WHEN ? THEN now() END
                WHERE workspace_id=? AND owner_id=?
                """,
                        confirmed ? "POSTED" : "FAILED",
                        confirmed ? "PRESENT" : "UNKNOWN",
                        confirmed ? original.getExternalRef() : null,
                        confirmed ? url : null,
                        original.getExternalRef(),
                        url,
                        confirmed,
                        workspace.getId(),
                        edit);
        jdbc.update("DELETE FROM feedback WHERE workspace_id=? AND id=?", workspace.getId(), originalFeedback);

        assertThat(commentsToRemove()).containsExactly(url);
        assertThat(provider.physical).containsKey(original.getId());

        var removal = context.getBean(CommentRemoval.class);
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            removal.lock(workspace.getId(), edit, developerId);
            removal.ask(workspace.getId(), edit, developerId);
        });
        newSender().send(workspace.getId(), edit);

        assertThat(provider.physical).doesNotContainKey(original.getId());
    }

    @Test
    void shouldRefuseToRetryAnEarlierEditAsANewPost() {
        prepare(false);
        jdbc.update("""
                UPDATE feedback SET state='FAILED', composition=jsonb_build_object('editOf',id)
                WHERE workspace_id=? AND id=?
                """, workspace.getId(), feedbackId);
        PostgreSQLTestContainer.ownerJdbc().update("""
                UPDATE comment_placement SET state='FAILED'
                WHERE workspace_id=? AND owner_id=?
                """, workspace.getId(), feedbackId);
        context.getBean(FeedbackSendQueue.class).queue(current(), FeedbackSendAction.POST, FeedbackSendState.DONE);

        assertThatThrownBy(() -> store.retry(workspace.getId(), feedbackId, developerId))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("This feedback cannot be retried.");
    }

    @Test
    void shouldKeepAConfirmedThreadReferenceImmutableInPostgreSQL() {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        UUID copyId = children().getFirst().getId();
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE comment_placement SET thread_ref='owned-thread' WHERE workspace_id=? AND copy_id=?",
                        workspace.getId(),
                        copyId);
        assertThatThrownBy(() -> PostgreSQLTestContainer.ownerJdbc()
                        .update(
                                "UPDATE comment_placement SET thread_ref='another-thread' WHERE workspace_id=? AND copy_id=?",
                                workspace.getId(),
                                copyId))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("thread binding is immutable");
        assertThat(copies.findById(copyId).orElseThrow().getThreadRef()).isEqualTo("owned-thread");
    }

    private static Instant tomorrow() {
        return Instant.now().plus(Duration.ofDays(1));
    }

    /** What the developer's erasure asks an administrator to remove from the work. */
    private List<String> commentsToRemove() {
        var developer = new PersonScope(developerId, List.of(), List.of());
        var store = personDataSteps.of(personData).stream()
                .filter(contributor -> contributor.store().equals("feedback_copy"))
                .findFirst()
                .orElseThrow();
        var selected = store.select(developer);
        return personDataSteps.asStepOf(developer, () -> store.externalDeliveries(selected)).stream()
                .map(ExternalDelivery::locator)
                .toList();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEraseTheReceiptOfADeletedComment(boolean eraseAccount) {
        developerId = anotherMember("departing-author", "879" + workspace.getId());
        prepareDelivery();
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        var original = children().getFirst();
        String url = Objects.requireNonNull(original.getExternalUrl());
        deletedOnWork(original);
        assertThat(commentsToRemove()).containsExactly(url);

        if (eraseAccount) {
            assertThatThrownBy(() -> context.getBean(AccountPurger.class).purge(developerId))
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessage("Account erasure has not completed");
            UUID request = Objects.requireNonNull(jdbc.queryForObject(
                    "SELECT id FROM person_data_request WHERE (scope_json::jsonb)->>'accountId'=?",
                    UUID.class,
                    Long.toString(developerId)));
            var erasure = context.getBean(PersonDataService.class);
            var stopped = erasure.get(request);
            assertThat(stopped.request().getState()).isEqualTo(PersonDataRequest.State.FAILED);
            assertThat(stopped.request().getFailureCode()).isEqualTo("EXTERNAL_COPIES_REQUIRE_REMOVAL");
            assertThat(stopped.externalDeliveries()).containsExactly(new ExternalDelivery(workspace.getId(), url));
            assertThat(children()).extracting(FeedbackCopy::getId).containsExactly(original.getId());

            long admin = Objects.requireNonNull(
                    persistOrganizationAdmin("Administrator").getId());
            erasure.requestErasure(request, admin, true, false);
            erasure.run(request);
            assertThat(erasure.get(request).request().getState()).isEqualTo(PersonDataRequest.State.COMPLETE);
            assertThat(context.getBean(AccountRepository.class)
                            .findById(developerId)
                            .orElseThrow()
                            .getStatus())
                    .isEqualTo(Account.Status.DELETED);
        } else {
            retentionService.purgeWorkspace(workspace.getId(), tomorrow());
            assertThat(feedback.findById(feedbackId)).isEmpty();
        }
        assertThat(children()).isEmpty();
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT copy_id FROM comment_placement WHERE workspace_id=? AND copy_id=?",
                                UUID.class,
                                workspace.getId(),
                                original.getId()))
                .isEmpty();
    }
}
