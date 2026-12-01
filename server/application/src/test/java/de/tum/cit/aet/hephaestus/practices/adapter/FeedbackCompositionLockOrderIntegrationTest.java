package de.tum.cit.aet.hephaestus.practices.adapter;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.conversation.ConversationErasureInterleavings;
import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.integration.core.item.Item;
import de.tum.cit.aet.hephaestus.integration.core.item.ItemRepository;
import de.tum.cit.aet.hephaestus.integration.core.spi.ItemKind;
import de.tum.cit.aet.hephaestus.practices.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.model.Result;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.practices.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.practices.spi.ConversationFeedbackErasure;
import de.tum.cit.aet.hephaestus.practices.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.practices.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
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
 * review, the results and the feedback in that order too, or each holds a row that the other waits for.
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
    private TransactionTemplate transactions;

    @Autowired
    private JdbcClient sql;

    @Autowired
    private JdbcTemplate jdbc;

    private record ThreadRows(long source, UUID review, UUID result, UUID feedback) {}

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

    private void lock(String query, UUID id) {
        sql.sql(query).param("id", id).query(UUID.class).list();
    }

    /** A thread with a result and the feedback on it, which a recomposition of its review locks. */
    private ThreadRows thread(Scenario scenario) {
        var item = new Item();
        item.setWorkspaceId(scenario.workspace().getId());
        item.setKind(THREAD);
        item.setSourceId(ThreadLocalRandom.current().nextLong(1_000_000_000_000L, Long.MAX_VALUE));
        item.setCreatedAt(Instant.now().minusSeconds(3600));
        items.saveAndFlush(item);
        var on = new Scenario(scenario.workspace(), scenario.account(), scenario.practice(), item);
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
        long source = Objects.requireNonNull(item.getSourceId());
        return new ThreadRows(source, result.getReviewId(), result.getId(), feedback);
    }

    private boolean exists(String table, UUID id) {
        return sql.sql("SELECT count(*) FROM " + table + " WHERE id = :id")
                        .param("id", id)
                        .query(Long.class)
                        .single()
                > 0;
    }
}
