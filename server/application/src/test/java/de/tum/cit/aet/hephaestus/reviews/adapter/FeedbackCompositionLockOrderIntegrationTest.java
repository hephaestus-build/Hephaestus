package de.tum.cit.aet.hephaestus.reviews.adapter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyUnresolved;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationErasureInterleavings;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackPreparationStore;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackPersonErasureService;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackBasisInput;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ResultCurrentness;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultEndReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultStore;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.HeapOrder;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemErasure;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicReference;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A channel erasure against a feedback composition that replaces feedback on the erased results, in
 * both orders ({@link ConversationErasureInterleavings}). The composer locks its review, share-locks the results
 * that it cites, then locks the feedback that it replaces ({@code FeedbackPreparationStore}). The erasure must take the
 * review, the results and the feedback in that order too, or each holds a row that the other waits for. Also, the
 * composer locks the results that it cites in id order, as the erasure and an end lock them.
 */
class FeedbackCompositionLockOrderIntegrationTest extends BaseIntegrationTest {
    private static final int ROUNDS = 2;
    private static final ItemKind PULL_REQUEST = new ItemKind("scm.pull_request");
    private static final ItemKind THREAD = new ItemKind("chat.thread");

    @Autowired
    private OwnerScope owners;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ItemRepository items;

    @Autowired
    private List<ItemErasure> modules;

    @Autowired
    private SlackChannelErasure channels;

    @Autowired
    private FeedbackPreparationStore preparations;

    @Autowired
    private SlackPersonErasureService optOuts;

    @Autowired
    private ResultStore resultStore;

    @Autowired
    private ResultCurrentness currentness;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcClient sql;

    @Autowired
    private JdbcTemplate jdbc;

    private record ThreadRows(long source, UUID review, UUID result, UUID feedback) {}

    private record CitedPair(String channel, UUID composerReview, UUID earlier, UUID later) {}

    private record OptOutRound(Scenario scenario, Result result, UUID feedback) {}

    private record OptOutOutcome(
            @Nullable RuntimeException erasure, @Nullable RuntimeException composer) {}

    /** Neither side aborts, and the erasure removes the feedback whichever side came first. */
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
                    modules.forEach(module ->
                            module.erase(ws, THREAD, List.of(current.get().source()), ItemErasure.Reason.REMOVED_HERE));
                    hold.run();
                }),
                hold -> transactions.executeWithoutResult(status -> {
                    var thread = current.get();
                    lock("SELECT id FROM review WHERE id = :id FOR UPDATE", thread.review());
                    hold.run();
                    lock("SELECT id FROM result WHERE id = :id ORDER BY id FOR SHARE", thread.result());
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
     * A composer cites two results of a Slack channel in the reverse of their id order, and the real channel
     * erasure locks them in id order ({@code DerivedResultEraser}). The composer side runs the
     * real {@code FeedbackPreparationStore} as far as its writes: the draft names no developer, so the store refuses it
     * after it locked the review and held the cited results. Then the side takes by hand the key shares that the basis
     * rows' foreign keys take, in ordinal order. Without the hold first, the composer would hold the later result
     * and wait for the earlier, the erasure would hold the earlier and wait for the later, and one would abort.
     */
    @Test
    void shouldHoldCitedResultsInIdOrder() {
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
                    assertThatThrownBy(() -> preparations.prepareAll(ws, pair.composerReview(), List.of(draft), null))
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

    /**
     * A text holds two results of one work in id order while the work's open results end. An end that took the rows as
     * it met them would hold the later result and wait for the earlier one: the table stores the later one first, and
     * an index would give the results of two practices in the order of the practices.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldEndOpenResultsInIdOrder(boolean oneByOne) {
        Scenario scenario = data.scenario(PULL_REQUEST, DefinitionTestFixtures.definition());
        long ws = scenario.workspace().getId();
        var pair = citedPair(scenario);
        UUID earlier = pair.earlier();
        UUID later = pair.later();
        long work = sql.sql("SELECT item_id FROM result WHERE id = :id")
                .param("id", earlier)
                .query(Long.class)
                .single();
        HeapOrder.store("result", List.of(later, earlier));

        var outcome = meetings.meet(
                Tx.stopping(
                        () -> transactions.execute(status -> {
                            lock("SELECT id FROM result WHERE id = :id FOR SHARE", earlier);
                            lock("SELECT id FROM result WHERE id = :id FOR SHARE", later);
                            return "held";
                        }),
                        "FOR SHARE"),
                Tx.running(() -> transactions.execute(status -> {
                    // Without an index, PostgreSQL meets the rows as the table stores them.
                    jdbc.execute("SET LOCAL enable_indexscan = off");
                    jdbc.execute("SET LOCAL enable_bitmapscan = off");
                    if (oneByOne) currentness.end(ws, work, Set.of(earlier, later));
                    else resultStore.endCurrent(ws, work, ResultEndReason.WORK_CHANGED, Instant.now());
                    return "ended";
                })));

        assertThat(outcome.secondWaited()).isTrue();
        assertThat(sql.sql("SELECT count(*) FROM result WHERE item_id = :work AND ended_at IS NOT NULL")
                        .param("work", work)
                        .query(Long.class)
                        .single())
                .isEqualTo(2);
    }

    /**
     * A Slack opt-out erases the conversation results about its person while a composer writes feedback on one of them.
     * The composer's feedback has a copy whose provider write started and never settled. Either the opt-out sees that
     * feedback and its copy custody refuses, or the composer's write waits for the opt-out and then fails on the deleted
     * result. The opt-out locks the results before it reads their feedback, so no feedback that commits while it waits
     * passes without that check. It also holds the workspace's context fence, so no turn claims that feedback meanwhile.
     */
    @Test
    void shouldSeeOrStopFeedbackComposedDuringAnOptOut() {
        var current = new AtomicReference<>(optOutRound());
        var outcome = new AtomicReference<>(new OptOutOutcome(null, null));

        ConversationErasureInterleavings.inBothOrders(
                jdbc,
                ROUNDS,
                hold -> {
                    var round = current.get();
                    try {
                        transactions.executeWithoutResult(status -> {
                            optOuts.erasePerson(
                                    round.scenario().workspace().getId(),
                                    round.scenario().account().getId(),
                                    null);
                            hold.run();
                        });
                    } catch (PersonDataCopyUnresolved refused) {
                        outcome.set(new OptOutOutcome(refused, outcome.get().composer()));
                    }
                },
                hold -> {
                    var round = current.get();
                    try {
                        transactions.executeWithoutResult(status -> {
                            compose(round);
                            hold.run();
                        });
                    } catch (DataIntegrityViolationException stopped) {
                        outcome.set(new OptOutOutcome(outcome.get().erasure(), stopped));
                    }
                },
                order -> {
                    var round = current.get();
                    var seen = outcome.get();
                    if (order == ConversationErasureInterleavings.Order.ERASER_FIRST) {
                        assertThat(seen.erasure()).as("opt-out, %s", order).isNull();
                        assertThat(seen.composer()).as("composer, %s", order).isNotNull();
                        assertThat(exists("result", round.result().getId()))
                                .as("result, %s", order)
                                .isFalse();
                    } else {
                        assertThat(seen.composer()).as("composer, %s", order).isNull();
                        assertThat(seen.erasure()).as("opt-out, %s", order).isNotNull();
                        assertThat(exists("result", round.result().getId()))
                                .as("result, %s", order)
                                .isTrue();
                    }
                    // Erased or kept, never deleted unchecked: a kept feedback keeps its copy for the delivery check.
                    assertThat(exists("feedback", round.feedback()))
                            .as("feedback, %s", order)
                            .isEqualTo(order == ConversationErasureInterleavings.Order.HANDOFF_FIRST);
                    outcome.set(new OptOutOutcome(null, null));
                    current.set(optOutRound());
                });
    }

    /** A new workspace whose developer has one result on a chat thread, and the id of the feedback to compose on it. */
    private OptOutRound optOutRound() {
        Scenario scenario = data.scenario(PULL_REQUEST, DefinitionTestFixtures.definition());
        var on = onThread(scenario, ThreadLocalRandom.current().nextLong(1_000_000_000_000L, Long.MAX_VALUE));
        Result result = data.result(on, ResultOutcome.NOT_MET, Instant.now());
        assertThat(result.getDeveloperId()).isEqualTo(scenario.account().getId());
        return new OptOutRound(scenario, result, UUID.randomUUID());
    }

    /** The composer's writes: the feedback, its basis on the result, and a copy whose provider write started. */
    private void compose(OptOutRound round) {
        Result result = round.result();
        long developer = Objects.requireNonNull(round.scenario().account().getId());
        sql.sql(
                        "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,"
                                + "created_at)"
                                + " VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,'ON_WORK','READY','Review this.',:at)")
                .param("id", round.feedback())
                .param("ws", result.getWorkspaceId())
                .param("review", result.getReviewId())
                .param("item", result.getItemId())
                .param("developer", developer)
                .param("at", Timestamp.from(Instant.now()))
                .update();
        sql.sql("INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(:id,:ws,:feedback,:result,:developer,0)")
                .param("id", FeedbackIds.basis(round.feedback(), result.getId(), null))
                .param("ws", result.getWorkspaceId())
                .param("feedback", round.feedback())
                .param("result", result.getId())
                .param("developer", developer)
                .update();
        owners.ofWorkspaceJob(result.getWorkspaceId());
        sql.sql("""
                WITH stored AS (
                    INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position)
                    VALUES (:id,:ws,:feedback,'SUMMARY',0) RETURNING id,workspace_id,feedback_id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at)
                SELECT id,workspace_id,feedback_id,'PRESENT','UNKNOWN','WRITE_STARTED',:at FROM stored
                """)
                .param("id", UUID.randomUUID())
                .param("ws", result.getWorkspaceId())
                .param("feedback", round.feedback())
                .param("at", Timestamp.from(Instant.now()))
                .update();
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
        // A second current result of one practice on one item needs another person (uk_result_current).
        var colleague = new Scenario(on.workspace(), data.member(ws), on.practice(), on.item());
        UUID other =
                data.result(colleague, ResultOutcome.NOT_MET, Instant.now()).getId();
        boolean ordered = one.toString().compareTo(other.toString()) < 0;
        // Each round's composer review has its own work, so its current result is new (uk_result_current).
        // It still runs, because the store takes new feedback for no other review.
        UUID composerReview = data.result(
                        data.onOtherWork(scenario), ResultOutcome.MET, Instant.now(), ReviewStatus.RUNNING)
                .getReviewId();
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
        sql.sql(
                        "INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,"
                                + "created_at,delivered_at)"
                                + " VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,'ON_WORK','DELIVERED','Review this.',:at,:at)")
                .param("id", feedback)
                .param("ws", result.getWorkspaceId())
                .param("review", result.getReviewId())
                .param("item", result.getItemId())
                .param("developer", scenario.account().getId())
                .param("at", Timestamp.from(Instant.now()))
                .update();
        sql.sql("INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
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
