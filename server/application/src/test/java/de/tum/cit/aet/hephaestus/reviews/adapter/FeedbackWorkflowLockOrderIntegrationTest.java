package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationErasureInterleavings;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationErasureInterleavings.Order;
import de.tum.cit.aet.hephaestus.mentor.feedback.WorkflowFeedbackStore;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.events.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.mentor.integrations.slack.events.SlackPersonErasureService;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

class FeedbackWorkflowLockOrderIntegrationTest extends BaseIntegrationTest {
    private static final ItemKind PULL_REQUEST = new ItemKind("scm.pull_request");
    private static final ItemKind THREAD = new ItemKind("chat.thread");

    @Autowired
    private OwnerScope owners;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ItemRepository items;

    @Autowired
    private SlackChannelErasure channels;

    @Autowired
    private SlackPersonErasureService optOuts;

    @Autowired
    private WorkflowFeedbackStore feedback;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private JdbcClient sql;

    private record ThreadRows(Scenario scenario, String channel) {}

    private record WriteRound(ThreadRows thread, Result result, FeedbackDraft draft) {}

    private record CitedPair(ThreadRows thread, UUID review, UUID earlier, UUID later) {}

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldOrderFeedbackWithChannelErasureAndAiOptOut(boolean optOut) {
        var round = new AtomicReference<>(writeRound());
        var refused = new AtomicBoolean();
        ConversationErasureInterleavings.inBothOrders(
                jdbc,
                1,
                hold -> transactions.executeWithoutResult(status -> {
                    var current = round.get();
                    var draft = current.draft();
                    if (optOut) optOuts.erasePerson(draft.workspaceId(), "T1", draft.developerId(), null);
                    else channels.erase(draft.workspaceId(), current.thread().channel(), Instant.now());
                    hold.run();
                }),
                hold -> {
                    var draft = round.get().draft();
                    try {
                        transactions.executeWithoutResult(status -> {
                            owners.ofWorkspaceJob(draft.workspaceId());
                            feedback.write(draft.workspaceId(), draft.reviewId(), List.of(draft));
                            assertThat(exists("feedback", draft.id())).isTrue();
                            hold.run();
                        });
                    } catch (ResponseStatusException stopped) {
                        assertThat(stopped.getStatusCode().value()).isEqualTo(409);
                        refused.set(true);
                    }
                },
                order -> {
                    var current = round.get();
                    assertThat(refused.getAndSet(false)).isEqualTo(order == Order.ERASER_FIRST);
                    assertThat(exists("result", current.result().getId())).isFalse();
                    assertThat(exists("feedback", current.draft().id())).isFalse();
                    round.set(writeRound());
                });
    }

    @Test
    void shouldHoldCitedResultsInIdOrderBeforeWriting() {
        var scenario = data.scenario(PULL_REQUEST, DefinitionTestFixtures.definition());
        long workspace = scenario.workspace().getId();
        var pair = new AtomicReference<>(citedPair(scenario));
        ConversationErasureInterleavings.inBothOrders(
                jdbc,
                1,
                hold -> transactions.executeWithoutResult(status -> {
                    channels.erase(workspace, pair.get().thread().channel(), Instant.now());
                    hold.run();
                }),
                hold -> transactions.executeWithoutResult(status -> {
                    var current = pair.get();
                    owners.ofWorkspaceJob(workspace);
                    // This draft is refused after the writer locks its support. The following two locks are those
                    // that the basis rows would take in ordinal order when the draft is valid.
                    status.setRollbackOnly();
                    var reversed = draft(
                            workspace,
                            current.review(),
                            0,
                            new FeedbackBasisInput(current.later(), null, 0),
                            new FeedbackBasisInput(current.earlier(), null, 1));
                    assertThatThrownBy(() -> feedback.write(workspace, current.review(), List.of(reversed)))
                            .isInstanceOf(IllegalArgumentException.class);
                    lockBasis(current.later());
                    hold.run();
                    lockBasis(current.earlier());
                }),
                order -> {
                    assertThat(exists("result", pair.get().earlier())).isFalse();
                    assertThat(exists("result", pair.get().later())).isFalse();
                    pair.set(citedPair(scenario));
                });
    }

    private WriteRound writeRound() {
        var thread = thread(data.scenario(PULL_REQUEST, DefinitionTestFixtures.definition()));
        long person = Objects.requireNonNull(thread.scenario().account().getId());
        jdbc.update("""
                WITH provider AS (INSERT INTO identity_provider(type,server_url) VALUES ('GITLAB',?) RETURNING id)
                INSERT INTO identity(account_id,provider_id,provider_user_key,linked_via)
                SELECT ?,id,?,'MANUAL' FROM provider
                """, "https://" + UUID.randomUUID() + ".example.test", person, Long.toString(person));
        var result = data.result(thread.scenario(), ResultOutcome.NOT_MET, Instant.now(), ReviewStatus.RUNNING);
        var draft = draft(
                result.getWorkspaceId(), result.getReviewId(), person, new FeedbackBasisInput(result.getId(), null, 0));
        return new WriteRound(thread, result, draft);
    }

    private CitedPair citedPair(Scenario scenario) {
        var thread = thread(scenario);
        long workspace = scenario.workspace().getId();
        var on = thread.scenario();
        var colleague = new Scenario(on.workspace(), data.member(workspace), on.practice(), on.item());
        var ids = Arrays.asList(
                data.result(on, ResultOutcome.NOT_MET, Instant.now()).getId(),
                data.result(colleague, ResultOutcome.NOT_MET, Instant.now()).getId());
        ids.sort(Comparator.comparing(UUID::toString));
        var review = data.result(data.onOtherWork(scenario), ResultOutcome.MET, Instant.now(), ReviewStatus.RUNNING);
        return new CitedPair(thread, review.getReviewId(), ids.getFirst(), ids.getLast());
    }

    private ThreadRows thread(Scenario scenario) {
        long workspace = scenario.workspace().getId();
        String channel = "C-" + UUID.randomUUID().toString().substring(0, 8);
        long source = sql.sql("""
                INSERT INTO slack_thread(workspace_id,slack_team_id,slack_channel_id,slack_thread_ts)
                VALUES (:workspace,'T1',:channel,'1700000000.000001') RETURNING id
                """)
                .param("workspace", workspace)
                .param("channel", channel)
                .query(Long.class)
                .single();
        var item = new Item();
        item.setWorkspaceId(workspace);
        item.setKind(THREAD);
        item.setSourceId(source);
        item.setCreatedAt(Instant.now().minusSeconds(3600));
        return new ThreadRows(
                new Scenario(scenario.workspace(), scenario.account(), scenario.practice(), items.saveAndFlush(item)),
                channel);
    }

    private static FeedbackDraft draft(long workspace, UUID review, long person, FeedbackBasisInput... basis) {
        return new FeedbackDraft(
                        UUID.randomUUID(),
                        workspace,
                        review,
                        null,
                        person,
                        FeedbackDestination.PRACTICE_PAGE,
                        FeedbackState.READY,
                        null,
                        "Check the failure cause.",
                        List.of(basis),
                        List.of(),
                        Map.of(),
                        null,
                        null)
                .withCopiedPeople(List.of());
    }

    private void lockBasis(UUID id) {
        sql.sql("SELECT id FROM result WHERE id = :id FOR KEY SHARE")
                .param("id", id)
                .query(UUID.class)
                .list();
    }

    private boolean exists(String table, UUID id) {
        return sql.sql("SELECT EXISTS(SELECT 1 FROM " + table + " WHERE id = :id)")
                .param("id", id)
                .query(Boolean.class)
                .single();
    }
}
