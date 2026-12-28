package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.auth.AccountPurger;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.mentor.adapter.privacy.PracticesPersonDataCatalog;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRetentionService;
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

@Tag("integration")
class EarlierEditIntegrationTest extends AbstractFeedbackDeliveryIntegrationTest {
    @Autowired
    ResultRetentionService retentionService;

    @Autowired
    PracticesPersonDataCatalog personData;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldFindTheAddressOfAnEarlierEditAfterItsPredecessorIsGone(boolean confirmed) {
        prepare(false);
        sender.send(workspace.getId(), feedbackId);
        var original = children().getFirst();
        var originalFeedback = feedbackId;
        String url = Objects.requireNonNull(original.getExternalUrl());
        createReviewOn(itemId);
        var result = negativeResult();
        UUID edit = EarlierEdits.store(context, originalFeedback, reviewId, "Earlier edit", result, result);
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
        var store = personData.contributors().stream()
                .filter(contributor -> contributor.store().equals("feedback_copy"))
                .findFirst()
                .orElseThrow();
        return store.externalDeliveries(store.select(developer)).stream()
                .map(PersonDataContributor.ExternalDelivery::locator)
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
            assertThat(stopped.externalDeliveries())
                    .containsExactly(new PersonDataContributor.ExternalDelivery(workspace.getId(), url));
            assertThat(children()).extracting(FeedbackCopy::getId).containsExactly(original.getId());

            long admin =
                    Objects.requireNonNull(persistInstanceAdmin("Administrator").getId());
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
