package de.tum.cit.aet.hephaestus.practices.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.conversation.ConversationErasureInterleavings;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.integration.core.item.Item;
import de.tum.cit.aet.hephaestus.integration.core.item.ItemRepository;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.integration.slack.events.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.feedback.FeedbackPreparationStore;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.practices.spi.ConversationFeedbackErasure;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * #5523 pair 2-1: a channel erasure against a feedback composition that replaces feedback on the erased results, in
 * both orders ({@link ConversationErasureInterleavings}). The composer locks its review, shares the keys of the results
 * that it cites, then locks the feedback that it replaces ({@code FeedbackPreparationStore}). The erasure must take the
 * review, the results and the feedback in that order too, or each holds a row that the other waits for. Pair 2-2: the
 * composer shares the keys of the results that it cites in id order, as the erasure locks them.
 */
class FeedbackCompositionLockOrderIntegrationTest extends BaseIntegrationTest {
    private static final int ROUNDS = 2;
    private static final ItemKind PULL_REQUEST = new ItemKind("scm.pull_request");
    private static final ItemKind THREAD = new ItemKind("chat.thread");

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ItemRepository items;

    @Autowired
    private ConversationFeedbackErasure erasure;

    @Autowired
    private ConversationContextLocks context;

    @Autowired
    private SlackChannelErasure channels;

    @Autowired
    private FeedbackPreparationStore preparations;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcClient sql;

    @Autowired
    private JdbcTemplate jdbc;

    private record ThreadRows(long source, UUID review, UUID result, UUID feedback) {}

    private record CitedPair(String channel, UUID composerReview, UUID earlier, UUID later) {}

    /** Case 2-A: neither side aborts, and the erasure removes the feedback whichever side came first. */
    @Test
    void shouldOrderARecompositionAndAChannelErasure() {
        // The practice reviews pull requests; its results can still name a thread, as ProviderDerivedErasure shows.
        Scenario scenario = data.scenario(PULL_REQUEST, DefinitionTestFixtures.definition());
        long ws = scenario.workspace().getId();
        var current = new AtomicReference<>(thread(scenario));

        ConversationErasureInterleavings.inBothOrders(
                jdbc,
                ROUNDS,
                hold -> transactions.executeWithoutResult(status -> {
                    context.exclude(List.of(ws));
                    erasure.eraseForThreads(ws, List.of(current.get().source()));
                    hold.run();
                }),
                hold -> transactions.executeWithoutResult(status -> {
                    var thread = current.get();
                    lock("SELECT id FROM review WHERE id = :id FOR UPDATE", thread.review());
                    hold.run();
                    lock("SELECT id FROM result WHERE id = :id ORDER BY id FOR KEY SHARE", thread.result());
                    lock("SELECT id FROM feedback WHERE id = :id FOR UPDATE", thread.feedback());
                }),
                order -> {
                    var thread = current.get();
                    assertThat(exists("feedback", thread.feedback()))
                            .as("feedback, %s", order)
                            .isFalse();
                    assertThat(exists("result", thread.result()))
                            .as("result, %s", order)
                            .isFalse();
                    current.set(thread(scenario));
                });
    }

    /**
     * Case 2-B: a composer cites two results of a Slack channel in the reverse of their id order, and the real channel
     * erasure locks them in id order ({@code DerivedResultEraser}, {@code AdviceRedaction}). The composer side runs the
     * real {@code FeedbackPreparationStore} as far as its writes: the draft names no developer, so the store refuses it
     * after it locked the review and shared the cited keys. Then the side takes by hand the key shares that the basis
     * rows' foreign keys take, in ordinal order. On main the store shared no key first: the composer held the later
     * result and waited for the earlier, the erasure held the earlier and waited for the later, and one aborted.
     */
    @Test
    void shouldShareCitedResultKeysInIdOrder() {
        Scenario scenario = data.scenario(PULL_REQUEST, DefinitionTestFixtures.definition());
        long ws = scenario.workspace().getId();
        var current = new AtomicReference<>(citedPair(scenario));

        ConversationErasureInterleavings.inBothOrders(
                jdbc,
                ROUNDS,
                hold -> transactions.executeWithoutResult(status -> {
                    channels.erase(ws, current.get().channel(), Instant.now());
                    hold.run();
                }),
                hold -> transactions.executeWithoutResult(status -> {
                    var pair = current.get();
                    // The refused draft marks the transaction for rollback; this side writes nothing either way.
                    status.setRollbackOnly();
                    var draft = unaddressed(ws, pair);
                    assertThatThrownBy(() -> preparations.prepareRepair(ws, pair.composerReview(), draft))
                            .isInstanceOf(IllegalArgumentException.class);
                    lock("SELECT id FROM result WHERE id = :id FOR KEY SHARE", pair.later());
                    hold.run();
                    lock("SELECT id FROM result WHERE id = :id FOR KEY SHARE", pair.earlier());
                }),
                order -> {
                    var pair = current.get();
                    assertThat(exists("result", pair.earlier()))
                            .as("earlier result, %s", order)
                            .isFalse();
                    assertThat(exists("result", pair.later()))
                            .as("later result, %s", order)
                            .isFalse();
                    current.set(citedPair(scenario));
                });
    }

    /** A draft that cites the later result first and names no developer: the store refuses it before it writes. */
    private static FeedbackDraft unaddressed(long ws, CitedPair pair) {
        return new FeedbackDraft(
                UUID.randomUUID(),
                ws,
                pair.composerReview(),
                null,
                0,
                FeedbackDestination.PRACTICE_PAGE,
                FeedbackState.READY,
                null,
                "Review this.",
                List.of(new FeedbackBasisInput(pair.later(), null, 0), new FeedbackBasisInput(pair.earlier(), null, 1)),
                List.of(),
                Map.of(),
                null,
                null);
    }

    /**
     * Two results on a thread of a new Slack channel, in id order as PostgreSQL compares a {@code uuid}, and a review
     * of other work to compose in: the erasure does not lock that review, so only the results order the two sides.
     */
    private CitedPair citedPair(Scenario scenario) {
        long ws = scenario.workspace().getId();
        String channel = "C-" + UUID.randomUUID().toString().substring(0, 8);
        long thread = sql.sql("INSERT INTO slack_thread(workspace_id,slack_channel_id,slack_thread_ts)"
                        + " VALUES(:ws,:channel,'1700000000.000001') RETURNING id")
                .param("ws", ws)
                .param("channel", channel)
                .query(Long.class)
                .single();
        var on = onThread(scenario, thread);
        UUID one = data.result(on, ResultOutcome.NOT_MET, Instant.now()).getId();
        UUID other = data.result(on, ResultOutcome.NOT_MET, Instant.now()).getId();
        boolean ordered = one.toString().compareTo(other.toString()) < 0;
        UUID composerReview =
                data.result(scenario, ResultOutcome.MET, Instant.now()).getReviewId();
        return new CitedPair(channel, composerReview, ordered ? one : other, ordered ? other : one);
    }

    private void lock(String query, UUID id) {
        sql.sql(query).param("id", id).query(UUID.class).list();
    }

    /** A thread with a result and the feedback on it, which a recomposition of its review locks. */
    private ThreadRows thread(Scenario scenario) {
        var on = onThread(scenario, ThreadLocalRandom.current().nextLong(1_000_000_000_000L, Long.MAX_VALUE));
        Result result = data.result(on, ResultOutcome.NOT_MET, Instant.now());
        UUID feedback = UUID.randomUUID();
        sql.sql("INSERT INTO feedback(id,workspace_id,review_id,item_id,person_account_id,destination,state,body,"
                        + "created_at,delivered_at)"
                        + " VALUES(:id,:ws,:review,:item,:developer,'ON_WORK','DELIVERED','Review this.',:at,:at)")
                .param("id", feedback)
                .param("ws", result.getWorkspaceId())
                .param("review", result.getReviewId())
                .param("item", result.getItemId())
                .param("developer", scenario.account().getId())
                .param("at", Timestamp.from(Instant.now()))
                .update();
        sql.sql("INSERT INTO feedback_basis(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(:id,:ws,:feedback,:result,:developer,0)")
                .param("id", FeedbackIds.basis(feedback, result.getId(), null))
                .param("ws", result.getWorkspaceId())
                .param("feedback", feedback)
                .param("result", result.getId())
                .param("developer", scenario.account().getId())
                .update();
        long source = Objects.requireNonNull(on.item().getSourceId());
        return new ThreadRows(source, result.getReviewId(), result.getId(), feedback);
    }

    /** The scenario on a chat thread with this source id, in the scenario's workspace. */
    private Scenario onThread(Scenario scenario, long source) {
        var item = new Item();
        item.setWorkspaceId(scenario.workspace().getId());
        item.setKind(THREAD);
        item.setSourceId(source);
        item.setCreatedAt(Instant.now().minusSeconds(3600));
        items.saveAndFlush(item);
        return new Scenario(scenario.workspace(), scenario.account(), scenario.practice(), item);
    }

    private boolean exists(String table, UUID id) {
        return sql.sql("SELECT count(*) FROM " + table + " WHERE id = :id")
                        .param("id", id)
                        .query(Long.class)
                        .single()
                > 0;
    }
}
