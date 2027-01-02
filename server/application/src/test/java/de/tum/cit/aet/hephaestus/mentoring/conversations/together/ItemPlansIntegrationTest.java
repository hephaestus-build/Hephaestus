package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.assertj.core.api.Assertions.within;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Effect;
import de.tum.cit.aet.hephaestus.context.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer.Done;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer.Reason;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer.Refused;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Became;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Told;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Update;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends.Start;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** The feedback plan of an item and the check before a send, against the reference cases of the session runtime. */
class ItemPlansIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final UUID P1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID P2 = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final UUID P3 = UUID.fromString("00000000-0000-0000-0000-000000000003");

    @Autowired
    private ItemPlans plans;

    @Autowired
    private ItemSends sends;

    @Autowired
    private RefusedRequests requests;

    @Autowired
    private SessionWords words;

    @Autowired
    private SessionItemReadRepository reads;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private SharedEventRecorder recorder;

    @Autowired
    private MeetingTransactions meetings;

    private long ws;
    private long item;
    private long maya;
    private long jonas;
    private String work;

    @BeforeEach
    void setUpItem() {
        ProviderUser author = persistUser("plan-maya");
        Workspace workspace = createWorkspace("plan", "Hephaestus", "plan-org", AccountType.ORG, author);
        ws = workspace.getId();
        maya = accountId(author);
        jonas = accountId(persistUser("plan-jonas"));
        item = newItem(ws, 7001);
        work = Sessions.shared(item);
    }

    @Autowired
    private PlanLock lock;

    @Autowired
    private SessionDeliveries deliveries;

    @Test
    void aReplayedRefusalDoesNotCountAsAnotherAnswer() {
        var wake = SessionWoken.from(ws, work, "inbox:1", Instant.EPOCH, item);
        transactions.executeWithoutResult(_ -> {
            owners.ofWorkspaceJob(ws);
            var input = new SessionDeliveries.Input(
                    2,
                    new ProviderVersion("rev"),
                    Effect.TURN,
                    new MessageId("m"),
                    null,
                    "t",
                    null,
                    List.of(),
                    false,
                    false,
                    null,
                    null,
                    work);
            lock.lock(ws, item).observed(wake, input, "question", List.of(), Stops.ONCE);
        });
        for (String call : List.of("first", "first", "next")) {
            transactions.executeWithoutResult(_ -> {
                owners.ofWorkspaceJob(ws);
                var question = deliveries
                        .question(ws, item, 2, wake.id(), new MessageId("m"), "t", new ProviderVersion("rev"))
                        .orElseThrow();
                assertThat(question.refusedBefore(call)).isEqualTo(call.equals("next"));
                if (question.refusedCall().isEmpty()) deliveries.refused(ws, item, wake.id(), call);
            });
        }
    }

    /** An edit asks again, but the person waited for the first answer only once. */
    @Test
    void shouldTimeAQuestionFromItsArrivalUntilItsFirstEnd() {
        fixtureSql.write(jdbc -> jdbc.update("UPDATE workspace SET practices_enabled = true WHERE id = ?", ws));
        long connection = WorkFixtures.active(ws, new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
        var asked = Instant.now().minus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.MILLIS);
        var edited = asked.plus(1, ChronoUnit.MINUTES);
        var first = ask("inbox:1", connection, 41, asked);
        var second = ask("inbox:2", connection, 42, edited);

        transactions.executeWithoutResult(_ -> {
            owners.ofWorkspaceJob(ws);
            assertThat(deliveries.eventOf(ws, item, second)).contains(42L);
            assertThat(deliveries.askedAt(ws, item, first)).contains(asked);
            assertThat(deliveries.askedAt(ws, item, second)).isEmpty();
            assertThat(deliveries.oldestQuestion()).contains(asked);
            assertThat(deliveries.decided(ws, item, first, Instant.now())).isTrue();
            assertThat(deliveries.decided(ws, item, first, Instant.now())).isFalse();
            assertThat(deliveries.oldestQuestion()).contains(edited);
            assertThat(deliveries.decided(ws, item, second, Instant.now())).isTrue();
            assertThat(deliveries.oldestQuestion()).isEmpty();
        });
    }

    /** A fault of our own server can hold a question for days. A wait on purpose is no fault, however long it takes. */
    @Test
    void shouldCountAnOldQuestionUnlessItsSessionWaitsOnPurpose() {
        fixtureSql.write(jdbc -> jdbc.update("UPDATE workspace SET practices_enabled = true WHERE id = ?", ws));
        long connection = WorkFixtures.active(ws, new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
        var asked = Instant.now().minus(3, ChronoUnit.DAYS).truncatedTo(ChronoUnit.MILLIS);
        // The listener opens the session after commit. The question counts on both sides of that commit.
        transactions.executeWithoutResult(_ -> {
            ask("inbox:1", connection, 41, asked);
            assertThat(deliveries.oldestQuestion()).contains(asked);
        });
        assertThat(oldestQuestion()).contains(asked);
        waits("gen_random_uuid()", "NULL");
        assertThat(oldestQuestion()).isEmpty();
        waits("gen_random_uuid()", "now() + interval '1 day'");
        assertThat(oldestQuestion()).isEmpty();
        waits("gen_random_uuid()", "now() - interval '1 minute'");
        assertThat(oldestQuestion()).contains(asked);
        waits("NULL", "NULL");
        assertThat(oldestQuestion()).contains(asked);

        fixtureSql.write(jdbc -> jdbc.update("UPDATE workspace SET status = 'SUSPENDED' WHERE id = ?", ws));
        assertThat(oldestQuestion()).isEmpty();
    }

    @Test
    void shouldDropAQuestionOnRemovedWorkFromTheOrganizationGauge() {
        fixtureSql.write(jdbc -> jdbc.update("UPDATE workspace SET practices_enabled = true WHERE id = ?", ws));
        long connection = WorkFixtures.active(ws, new ItemKind(ItemKind.GITHUB_PULL_REQUEST));
        var asked = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        ask("inbox:1", connection, 41, asked);
        assertThat(deliveries.oldestQuestion()).contains(asked);

        fixtureSql.write(jdbc -> {
            owners.ofWorkspaceJob(ws);
            assertThat(jdbc.update("UPDATE item SET removed_at = now() WHERE workspace_id = ? AND id = ?", ws, item))
                    .isOne();
        });
        assertThat(deliveries.oldestQuestion()).isEmpty();
    }

    private void waits(String id, String until) {
        fixtureSql.write(jdbc -> {
            owners.ofWorkspaceJob(ws);
            assertThat(jdbc.update(
                            "UPDATE session SET model_wait = " + id + ", model_wait_until = " + until
                                    + " WHERE workspace_id = ? AND address = ?",
                            ws,
                            work))
                    .isOne();
        });
    }

    /** As the gauge reads it: for the whole organization, with no workspace bound. */
    private Optional<Instant> oldestQuestion() {
        return deliveries.oldestQuestion();
    }

    private UUID ask(String cause, long connection, long event, Instant at) {
        var wake = SessionWoken.from(ws, work, cause, at, item);
        transactions.executeWithoutResult(_ -> {
            owners.ofWorkspaceJob(ws);
            var input = new SessionDeliveries.Input(
                    connection,
                    new ProviderVersion("rev"),
                    Effect.TURN,
                    new MessageId("m"),
                    null,
                    "t",
                    null,
                    List.of(),
                    false,
                    false,
                    event,
                    at,
                    work);
            lock.lock(ws, item).observed(wake, input, "question", List.of(), Stops.ONCE);
        });
        return wake.id();
    }

    @Test
    void shouldChangeNothingWhenTheSameNewsArrivesAgain() {
        review("review-1", "A", open(P1, maya));
        Picture before = plans.picture(ws, item);

        review("review-1", "A", open(P1, maya));

        assertThat(plans.picture(ws, item)).isEqualTo(before);
        long reply = plans.reply(ws, item, "reply-1", "t1");
        assertThat(plans.reply(ws, item, "reply-1", "t1")).isEqualTo(reply);
        assertThat(plans.push(ws, item, "push-1", "B")).isEqualTo(plans.push(ws, item, "push-1", "B"));
        assertThat(plans.picture(ws, item).revision()).isEqualTo("B");
    }

    @Test
    void shouldWakeOnlyTheSessionsThatTheNewsConcerns() {
        String mayas = Sessions.personal(ws, maya);

        assertThat(wokenBy(() -> review("review-1", "A", open(P1, maya), open(P2, jonas))))
                .containsExactlyInAnyOrder(work, mayas, Sessions.personal(ws, jonas));
        assertThat(wokenBy(() -> review("review-1", "A", open(P1, maya)))).isEmpty();
        assertThat(wokenBy(() -> plans.disputeDecided(
                        ws, item, UUID.randomUUID(), List.of(PlanUpdates.said(P1, Told.onWork(People.person(maya)))))))
                .isEmpty();
        assertThat(wokenBy(() -> plans.disputeDecided(
                        ws,
                        item,
                        UUID.randomUUID(),
                        List.of(PlanUpdates.changed(P1, Told.onWork(People.person(maya)))))))
                .containsExactlyInAnyOrder(work, mayas);
        assertThat(wokenBy(() -> plans.push(ws, item, "push-1", "B"))).containsExactly(work);
        assertThat(wokenBy(() -> sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK)))))
                .isEmpty();
        // The tool refused the text after the session had ended its turn, so the session hears it.
        assertThat(wokenBy(() -> sends.failed(ws, item, "w1", "no access"))).containsExactly(work);
    }

    /** The end of a review reads the plan before it takes the lock, and the session leaves an entry in between. */
    @Test
    void shouldEndAReviewOnThePlanAsTheSessionLeftIt() {
        review("review-1", "A", open(P1, maya));
        long before = n();

        var met = meetings.meet(
                Tx.stopping(
                        () -> Objects.requireNonNull(transactions.execute(_ -> {
                            plans.picture(ws, item);
                            return plans.reviewEnded(ws, item, "ended-1");
                        })),
                        "feedback_delivery"),
                Tx.running(() ->
                        plans.leave(ws, item, work, key(P1, maya, Place.WORK), "It is fixed.", Entry.Because.FIXED)));

        assertThat(met.second()).isInstanceOf(Done.class);
        assertThat(met.first()).isEqualTo(before + 2).isEqualTo(n());
        assertThat(entry(P1, maya, Place.WORK).state()).isEqualTo(Entry.State.CLOSED);
    }

    @Test
    void shouldPlanOneEntryForEachPersonAndPlace() {
        review(
                "review-1",
                "A",
                PlanUpdates.said(P1, Told.onWork(People.person(maya)), Told.onWork(People.person(jonas))));

        assertThat(plans.picture(ws, item).entries())
                .extracting(Entry::key, Entry::state)
                .containsExactlyInAnyOrder(
                        tuple(key(P1, maya, Place.WORK), Entry.State.PLANNED),
                        tuple(key(P1, maya, Place.PRIVATE), Entry.State.PLANNED),
                        tuple(key(P1, jonas, Place.WORK), Entry.State.PLANNED),
                        tuple(key(P1, jonas, Place.PRIVATE), Entry.State.PLANNED));
    }

    @Test
    void shouldKeepWhatIsForOnePersonOnlyOffTheWork() {
        review("review-1", "A", PlanUpdates.said(P1, Told.inPrivate(People.person(jonas))));

        assertThat(plans.picture(ws, item).entries())
                .extracting(Entry::key)
                .containsExactly(key(P1, jonas, Place.PRIVATE));
        assertThat(sends.send(ws, item, tell("w0", n(), List.of(), key(P1, jonas, Place.PRIVATE))))
                .isInstanceOfSatisfying(
                        Refused.class, refused -> assertThat(refused.reason()).isEqualTo(Reason.NOT_YOURS));
    }

    @Test
    void shouldPlanNoPrivateEntryForAToolAccountThatNoPersonHasLinked() {
        String outsider = People.toolAccount(4711);

        review("review-1", "A", PlanUpdates.said(P1, Told.onWork(outsider)));

        assertThat(plans.picture(ws, item).entries())
                .extracting(Entry::key)
                .containsExactly(new EntryKey(P1, outsider, Place.WORK));
        assertThat(sends.send(ws, item, tell("w1", n(), List.of(), new EntryKey(P1, outsider, Place.WORK))))
                .isInstanceOf(Done.class);
    }

    @Test
    void shouldLetNewsElsewherePassAndCarryAllNewsWithARefusal() {
        review("review-1", "A", open(P1, maya));
        long seen = n();
        plans.reply(ws, item, "reply-other", "t2");
        plans.reply(ws, item, "reply-here", "t1");

        Answer<Intent> refused =
                sends.send(ws, item, tell("w1", seen, List.of(Touch.thread("t1")), key(P1, maya, Place.WORK)));

        assertThat(refused).isInstanceOfSatisfying(Refused.class, answer -> {
            assertThat(answer.reason()).isEqualTo(Reason.STALE);
            assertThat(newsIds(answer)).containsExactly("reply-other", "reply-here");
        });
        assertThat(sends.send(ws, item, tell("w2", n(), List.of(Touch.thread("t1")), key(P1, maya, Place.WORK))))
                .isInstanceOf(Done.class);
    }

    @Test
    void shouldNotStopASendForNewsThatItsTextDoesNotDependOn() {
        review("review-1", "A", open(P1, maya));
        long seen = n();
        plans.reply(ws, item, "reply-other", "t2");

        assertThat(sends.send(ws, item, tell("w0", seen, List.of(Touch.thread("t1")), key(P1, maya, Place.WORK))))
                .isInstanceOf(Done.class);
    }

    @Test
    void shouldDelayASendInABusyThreadByOneReading() {
        review("review-1", "A", open(P1, maya));
        long seen = n();
        plans.reply(ws, item, "reply-1", "t1");
        List<String> thread = List.of(Touch.thread("t1"));
        assertThat(sends.send(ws, item, tell("w1", seen, thread, key(P1, maya, Place.WORK))))
                .isInstanceOf(Refused.class);
        long read = n();
        // The thread stays busy after the sender read it.
        plans.reply(ws, item, "reply-2", "t1");
        plans.reply(ws, item, "reply-3", "t1");

        assertThat(sends.send(ws, item, tell("w2", read, thread, key(P1, maya, Place.WORK))))
                .isInstanceOf(Done.class);
    }

    @Test
    void shouldRefuseEverySendThatWasDecidedBeforeANewRevision() {
        review("review-1", "A", open(P1, maya));
        long seen = n();
        plans.push(ws, item, "push-1", "B");

        assertThat(sends.send(ws, item, tell("w1", seen, List.of(), key(P1, maya, Place.WORK))))
                .isInstanceOf(Refused.class);
        // A reading does not let a sender pass a revision that it decided before.
        assertThat(sends.send(ws, item, tell("w2", seen, List.of(), key(P1, maya, Place.WORK))))
                .isInstanceOf(Refused.class);
        assertThat(sends.send(ws, item, tell("w3", n(), List.of(), key(P1, maya, Place.WORK))))
                .isInstanceOf(Done.class);
    }

    @Test
    void shouldGiveAnEntryToOneSendAndReturnTheFirstAnswerForTheSameKey() {
        review("review-1", "A", open(P1, maya));
        Send first = tell("w1", n(), List.of(), key(P1, maya, Place.WORK));

        Answer<Intent> saved = sends.send(ws, item, first);

        assertThat(saved).isInstanceOf(Done.class);
        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::held)
                .containsExactly(Entry.State.SAYING, "w1");
        assertThat(sends.send(ws, item, tell("w2", n(), List.of(), key(P1, maya, Place.WORK))))
                .isInstanceOfSatisfying(
                        Refused.class, refused -> assertThat(refused.reason()).isEqualTo(Reason.HELD));
        assertThat(sends.send(ws, item, first))
                .isInstanceOfSatisfying(
                        Done.class, again -> assertThat(again.value()).isEqualTo(((Done<Intent>) saved).value()));
    }

    @Test
    void shouldSayAnEntryOnlyFromAReceipt() {
        review("review-1", "A", open(P1, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK)));
        assertThat(sends.attempt(ws, item, "w1").go()).isTrue();

        sends.receipt(ws, item, "w1", "comment-9", List.of());

        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::held, Entry::receipt, Entry::owes)
                .containsExactly(Entry.State.SAID, null, "comment-9", false);
        assertThat(sends.attempt(ws, item, "w1").go()).isFalse();
    }

    @Test
    void shouldWithdrawOnlyTheExactDeletedReceiptAndHandleRepeatedNotificationsOnce() {
        review("review-1", "A", open(P1, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK)));
        sends.receipt(ws, item, "w1", "issue:9", List.of());
        long before = n();
        plans.removed(ws, item, List.of("review:9"));
        assertThat(n()).isEqualTo(before);
        assertThat(entry(P1, maya, Place.WORK).tookBack()).isFalse();
        plans.removed(ws, item, List.of("issue:9", "issue:9"));
        plans.removed(ws, item, List.of("issue:9"));
        assertThat(n()).isEqualTo(before + 1);
        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::receipt, Entry::tookBack, Entry::owes)
                .containsExactly(Entry.State.SAID, "issue:9", true, false);
        assertThat(entry(P1, maya, Place.PRIVATE).tookBack()).isFalse();
    }

    @Test
    void shouldNotStartASendThatARevisionMadeUnwantedAndFreeItsEntryWhenItEnds() {
        review("review-1", "A", open(P1, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK)));
        plans.push(ws, item, "push-1", "B");

        ItemSends.Go go = sends.attempt(ws, item, "w1");

        // The answer no changes nothing: the caller's transaction rolls back and reports the end on its own.
        assertThat(go.start()).isEqualTo(Start.STOPPED_BEFORE_A_TRY);
        assertThat(go.intent()).extracting(Intent::state).isEqualTo(Intent.State.SAVED);
        assertThat(entry(P1, maya, Place.WORK).state()).isEqualTo(Entry.State.SAYING);
        // The caller died before it reported the end: whoever asks again gets the same no and can end it.
        assertThat(sends.attempt(ws, item, "w1")).isEqualTo(go);

        sends.notAttempted(ws, item, "w1", "the tool was not reached");
        assertThat(sends.attempt(ws, item, "w1").start()).isEqualTo(Start.ENDED);

        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::held)
                .containsExactly(Entry.State.PLANNED, null);
        assertThat(sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK))))
                .isInstanceOfSatisfying(
                        Refused.class, refused -> assertThat(refused.reason()).isEqualTo(Reason.NOT_ALLOWED));
    }

    @Test
    void shouldHoldTheEntryOfAnUnwantedSendWhoseTryMayStillLand() {
        review("review-1", "A", open(P1, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK)));
        sends.attempt(ws, item, "w1");
        plans.push(ws, item, "push-1", "B");

        assertThat(sends.attempt(ws, item, "w1").start()).isEqualTo(Start.STOPPED_AFTER_A_TRY);
        assertThat(sends.attempt(ws, item, "w1").start()).isEqualTo(Start.STOPPED_AFTER_A_TRY);

        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::held)
                .containsExactly(Entry.State.SAYING, "w1");
        sends.receipt(ws, item, "w1", "comment-9", List.of());
        assertThat(entry(P1, maya, Place.WORK).state()).isEqualTo(Entry.State.SAID);
    }

    @Test
    void shouldLetATryStartAgainWhileTheSendIsStillWanted() {
        review("review-1", "A", open(P1, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK)));

        assertThat(sends.attempt(ws, item, "w1").go()).isTrue();
        // A try that met a rate limit wrote nothing and starts again.
        assertThat(sends.attempt(ws, item, "w1").go()).isTrue();
        plans.reply(ws, item, "reply-1", "t1");
        assertThat(sends.attempt(ws, item, "w1").go()).isTrue();
        assertThat(sends.attempt(ws, item, "unknown").intent()).isNull();
    }

    @Test
    void shouldFreeTheEntryWithTheReasonWhenTheToolRefusesTheSend() {
        review("review-1", "A", open(P1, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK)));
        sends.attempt(ws, item, "w1");
        long seen = n();

        sends.failed(ws, item, "w1", "The line is not part of the change.");

        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::held, Entry::reason)
                .containsExactly(Entry.State.PLANNED, null, "The line is not part of the change.");
        assertThat(sends.attempt(ws, item, "w1").go()).isFalse();
        assertThat(sends.send(ws, item, tell("w2", seen, List.of(), key(P1, maya, Place.WORK))))
                .isInstanceOfSatisfying(
                        Refused.class,
                        refused -> assertThat(newsWhat(refused))
                                .containsExactly("the tool refused the text: The line is not part of the change."));
        assertThat(sends.send(ws, item, tell("w3", n(), List.of(), key(P1, maya, Place.WORK))))
                .isInstanceOf(Done.class);
        assertThat(entry(P1, maya, Place.WORK).reason()).isNull();
    }

    @Test
    void shouldHoldAnEntryWhoseSendNobodyCanProveUntilAPersonSaysItIsNotThere() {
        review("review-1", "A", open(P1, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK)));
        sends.attempt(ws, item, "w1");

        sends.uncertain(ws, item, "w1");

        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::held, Entry::unsure)
                .containsExactly(Entry.State.SAYING, "w1", true);
        assertThat(sends.attempt(ws, item, "w1").go()).isFalse();
        assertThat(sends.send(ws, item, tell("w2", n(), List.of(), key(P1, maya, Place.WORK))))
                .isInstanceOfSatisfying(
                        Refused.class, refused -> assertThat(refused.reason()).isEqualTo(Reason.HELD));

        sends.settle(ws, item, "w1", maya, false);

        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::held, Entry::unsure)
                .containsExactly(Entry.State.PLANNED, null, false);
    }

    @Test
    void shouldKeepARefusedRequestForTheWorkSessionUntilItDecides() {
        String why = "no practice reviews this pull request.";
        review("review-1", "A", open(P1, maya));
        assertThat(wokenBy(() -> requests.refused(ws, item, "asked:GITHUB:44", "44", why)))
                .containsExactly(work);
        assertThat(requests.readWith(ws, item)).as("the review is news too").isEmpty();
        read(n() - 1);

        assertThat(wokenBy(() -> requests.refused(ws, item, "asked:GITHUB:44", "44", why)))
                .as("the comment arrived twice")
                .isEmpty();
        assertThat(requests.open(ws, item)).singleElement().satisfies(refusal -> {
            assertThat(refusal.id()).isEqualTo("asked:GITHUB:44");
            assertThat(refusal.thread()).isEqualTo("44");
            assertThat(refusal.why()).isEqualTo(why);
            assertThat(refusal.at()).isCloseTo(Instant.now(), within(1, ChronoUnit.MINUTES));
        });
        assertThat(requests.readWith(ws, item)).contains(n());

        requests.leave(ws, item, requests.open(ws, item).getFirst(), "no comment");

        assertThat(requests.open(ws, item)).isEmpty();
        assertThat(requests.readWith(ws, item)).contains(n());
        read(n());
        assertThat(requests.readWith(ws, item)).as("nothing is unread").contains(n());
    }

    @Test
    void shouldFreeTheEntryWhenALaterLookProvesThatAnUncertainSendWroteNothing() {
        review("review-1", "A", open(P1, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK)));
        sends.attempt(ws, item, "w1");
        sends.uncertain(ws, item, "w1");

        assertThat(wokenBy(() -> sends.failed(ws, item, "w1", "ABSENT"))).containsExactly(work);

        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::held, Entry::reason)
                .containsExactly(Entry.State.PLANNED, null, "ABSENT");
        assertThat(sends.attempt(ws, item, "w1").go()).isFalse();
    }

    @Test
    void shouldHoldAnUnprovenSendWhoseTryARestoreOfTheDatabaseForgot() {
        review("review-1", "A", open(P1, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK)));

        assertThat(wokenBy(() -> sends.uncertain(ws, item, "w1"))).containsExactly(work);

        assertThat(sends.hold(ws, item, "w1").orElseThrow().state()).isEqualTo(Intent.State.UNCERTAIN);
        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::held, Entry::unsure)
                .containsExactly(Entry.State.SAYING, "w1", true);
    }

    @Test
    void shouldSayAnUnprovenSendWhenAPersonSawItOrItsReceiptArrives() {
        review("review-1", "A", open(P1, maya), open(P2, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK)));
        sends.send(ws, item, tell("w2", n(), List.of(), key(P2, maya, Place.WORK)));
        sends.attempt(ws, item, "w1");
        sends.attempt(ws, item, "w2");
        sends.uncertain(ws, item, "w1");
        sends.uncertain(ws, item, "w2");

        sends.settle(ws, item, "w1", maya, true);
        sends.receipt(ws, item, "w2", "comment-9", List.of());

        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::unsure, Entry::receipt)
                .containsExactly(Entry.State.SAID, false, "seen by a person");
        assertThat(sends.settled(ws, item)).containsOnlyKeys(key(P1, maya, Place.WORK));
        assertThat(sends.settled(ws, item))
                .hasEntrySatisfying(
                        key(P1, maya, Place.WORK),
                        settled -> assertThat(settled.by()).isEqualTo(maya));
        assertThat(entry(P2, maya, Place.WORK))
                .extracting(Entry::state, Entry::unsure, Entry::receipt)
                .containsExactly(Entry.State.SAID, false, "comment-9");
    }

    /** An admin says the opposite later. The answer, who gave it and when stay those of the first person. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTheFirstAnswerWithItsPersonAndTimeWhenSomebodyElseSaysTheOpposite(boolean sent) {
        var told = key(P1, maya, Place.WORK);
        review("review-1", "A", open(P1, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), told));
        sends.attempt(ws, item, "w1");
        sends.uncertain(ws, item, "w1");
        sends.settle(ws, item, "w1", maya, sent);
        var send = sends.hold(ws, item, "w1").orElseThrow();
        var plan = plans.picture(ws, item);
        var settled = sends.settled(ws, item);
        assertThat(send.state()).isEqualTo(sent ? Intent.State.CONFIRMED : Intent.State.NOT_ATTEMPTED);
        assertThat(send.receipt()).isEqualTo(sent ? "seen by a person" : null);
        assertThat(settled).containsOnlyKeys(told);
        assertThat(settled.values()).extracting(ItemSends.Settled::by).containsExactly(maya);

        sends.settle(ws, item, "w1", jonas, !sent);

        assertThat(sends.settled(ws, item)).isEqualTo(settled);
        assertThat(sends.hold(ws, item, "w1")).contains(send);
        assertThat(plans.picture(ws, item)).isEqualTo(plan);
    }

    /** Both looked at the send before either could decide. The second one waits, and then it changes nothing. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTheFirstOfTwoOppositeAnswersThatMeet(boolean sentFirst) {
        unproven();

        var met = meetings.meet(
                Tx.stopping(answering(maya, sentFirst), "item_news_head"), Tx.running(answering(jonas, !sentFirst)));

        assertThat(met.secondWaited()).isTrue();
        assertThat(sends.hold(ws, item, "w1").orElseThrow().state())
                .isEqualTo(sentFirst ? Intent.State.CONFIRMED : Intent.State.NOT_ATTEMPTED);
        assertThat(entry(P1, maya, Place.WORK).state()).isEqualTo(sentFirst ? Entry.State.SAID : Entry.State.PLANNED);
        assertThat(sends.settled(ws, item).values())
                .extracting(ItemSends.Settled::by)
                .containsExactly(maya);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTheReceiptThatMeetsTheAnswerThatNothingWasSent(boolean receiptFirst) {
        unproven();
        Supplier<Long> receipt = () -> sends.receipt(ws, item, "w1", "comment-9", List.of());
        var answer = answering(maya, false);

        var met = meetings.meet(
                Tx.stopping(receiptFirst ? receipt : answer, "item_news_head"),
                Tx.running(receiptFirst ? answer : receipt));

        assertThat(met.secondWaited()).isTrue();
        assertThat(sends.hold(ws, item, "w1").orElseThrow())
                .extracting(Intent::state, Intent::receipt)
                .containsExactly(Intent.State.CONFIRMED, "comment-9");
        // After the answer the entry is free, so the late comment is news that stops the next send.
        assertThat(entry(P1, maya, Place.WORK).state())
                .isEqualTo(receiptFirst ? Entry.State.SAID : Entry.State.PLANNED);
        assertThat(sends.send(ws, item, tell("w2", n() - 1, List.of(), key(P1, maya, Place.WORK))))
                .isInstanceOfSatisfying(Refused.class, refused -> {
                    if (receiptFirst) assertThat(newsWhat(refused)).doesNotContain("sent after all");
                    else assertThat(newsWhat(refused)).containsExactly("sent after all");
                });
    }

    private void unproven() {
        review("review-1", "A", open(P1, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK)));
        sends.attempt(ws, item, "w1");
        sends.uncertain(ws, item, "w1");
    }

    /** The page of the plan looks up the send first, in the same transaction. */
    private Supplier<Long> answering(long person, boolean sent) {
        return () -> Objects.requireNonNull(transactions.execute(_ -> {
            assertThat(sends.find(ws, "w1")).isPresent();
            return sends.settle(ws, item, "w1", person, sent);
        }));
    }

    @Test
    void shouldStopEverySendWhenAnEndedSendLandedAfterAll() {
        review("review-1", "A", open(P1, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK)));
        sends.attempt(ws, item, "w1");
        plans.push(ws, item, "push-1", "B");
        sends.notAttempted(ws, item, "w1", "the tool was not reached");
        long seen = n();

        sends.receipt(ws, item, "w1", "comment-9", List.of());

        assertThat(entry(P1, maya, Place.WORK).state()).isEqualTo(Entry.State.PLANNED);
        assertThat(sends.send(ws, item, tell("w2", seen, List.of(), key(P1, maya, Place.WORK))))
                .isInstanceOfSatisfying(
                        Refused.class, refused -> assertThat(newsWhat(refused)).containsExactly("sent after all"));
    }

    @Test
    void shouldOweTheCorrectionWhenAToldResultIsWithdrawn() {
        review("review-1", "A", open(P1, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK)));
        sends.attempt(ws, item, "w1");
        sends.receipt(ws, item, "w1", "comment-9", List.of());

        plans.disputeDecided(ws, item, UUID.randomUUID(), List.of(PlanUpdates.gone(P1, Became.WITHDRAWN)));

        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::owes)
                .containsExactly(Entry.State.SAID, true);
        assertThat(entry(P1, maya, Place.PRIVATE))
                .extracting(Entry::state, Entry::reason)
                .containsExactly(Entry.State.CLOSED, "told on the work");
        Send takeBack = new Send(
                "w2",
                work,
                Intent.Kind.TAKE_BACK,
                List.of(key(P1, maya, Place.WORK)),
                List.of(),
                n(),
                "",
                List.of(),
                Map.of(),
                Set.of());
        assertThat(sends.send(ws, item, takeBack)).isInstanceOf(Done.class);
        sends.attempt(ws, item, "w2");
        sends.receipt(ws, item, "w2", "comment-10", List.of());
        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::owes, Entry::tookBack, Entry::receipt)
                .containsExactly(Entry.State.SAID, false, true, "comment-9");
    }

    @Test
    void shouldOweTheCorrectionWhenTheCheckChangesWhileItIsSent() {
        review("review-1", "A", open(P1, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK)));
        sends.attempt(ws, item, "w1");
        plans.disputeDecided(
                ws, item, UUID.randomUUID(), List.of(PlanUpdates.changed(P1, Told.onWork(People.person(maya)))));

        sends.receipt(ws, item, "w1", "comment-9", List.of());

        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::owes)
                .containsExactly(Entry.State.SAID, true);
    }

    @Test
    void shouldNotSayAgainWhatALaterReviewSeesAgainAndCloseWhatIsRepaired() {
        review("review-1", "A", open(P1, maya), open(P2, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK)));
        sends.attempt(ws, item, "w1");
        sends.receipt(ws, item, "w1", "comment-9", List.of());
        plans.push(ws, item, "push-1", "B");

        review("review-2", "B", open(P1, maya), PlanUpdates.gone(P2, Became.REPAIRED));

        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::owes)
                .containsExactly(Entry.State.SAID, false);
        assertThat(entry(P2, maya, Place.WORK))
                .extracting(Entry::state, Entry::reason)
                .containsExactly(Entry.State.CLOSED, "repaired");
    }

    @Test
    void shouldGiveAPrivateEntryToItsMentorOnly() {
        review(
                "review-1",
                "A",
                PlanUpdates.said(P1, Told.onWork(People.person(maya)), Told.onWork(People.person(jonas))));
        String personal = Sessions.personal(ws, maya);
        EntryKey own = key(P1, maya, Place.PRIVATE);

        assertThat(plans.take(ws, item, personal, "turn-1", List.of(key(P1, jonas, Place.PRIVATE)), false))
                .isInstanceOfSatisfying(
                        Refused.class, refused -> assertThat(refused.reason()).isEqualTo(Reason.NOT_YOURS));
        assertThat(plans.take(ws, item, personal, "turn-1", List.of(own), false))
                .isInstanceOf(Done.class);
        assertThat(plans.take(ws, item, personal, "turn-1", List.of(own), false))
                .isInstanceOf(Done.class);
        assertThat(plans.take(ws, item, personal, "turn-2", List.of(own), false))
                .isInstanceOfSatisfying(
                        Refused.class, refused -> assertThat(refused.reason()).isEqualTo(Reason.HELD));
        assertThat(plans.held(ws, item, personal)).containsExactly(new ItemPlans.Held(own, "turn-1"));

        var message = UUID.randomUUID();
        plans.spoken(ws, item, personal, "turn-1", "An answer.", message);
        plans.spoken(ws, item, personal, "turn-1", "An answer.", UUID.randomUUID());

        assertThat(entry(P1, maya, Place.PRIVATE))
                .extracting(Entry::state, Entry::held, Entry::receipt)
                .containsExactly(Entry.State.SAID, null, message.toString());
        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::elsewhere, Entry::reason)
                .containsExactly(Entry.State.PLANNED, false, null);
    }

    @Test
    void shouldNameWhatTheMentorToldBeforeAndMustCorrect() {
        review("review-1", "A", open(P1, maya), open(P2, maya));
        String personal = Sessions.personal(ws, maya);
        EntryKey told = key(P1, maya, Place.PRIVATE);
        plans.take(ws, item, personal, "turn-1", List.of(told), false);
        plans.spoken(ws, item, personal, "turn-1", "An answer.", UUID.randomUUID());
        plans.disputeDecided(ws, item, UUID.randomUUID(), List.of(PlanUpdates.gone(P1, Became.WITHDRAWN)));

        // The same request again gets the same answer.
        var both = List.of(told, key(P2, maya, Place.PRIVATE));
        for (int request = 0; request < 2; request++) {
            assertThat(plans.take(ws, item, personal, "turn-2", both, false))
                    .extracting("value")
                    .isEqualTo(new ItemPlans.Taken(List.of(told)));
        }
    }

    @Test
    void shouldFreeAPrivateEntryWhoseAnswerNeverCame() {
        review("review-1", "A", open(P1, maya));
        String personal = Sessions.personal(ws, maya);
        plans.take(ws, item, personal, "turn-1", List.of(key(P1, maya, Place.PRIVATE)), false);

        plans.spoken(ws, item, personal, "turn-1", null, null);

        assertThat(entry(P1, maya, Place.PRIVATE))
                .extracting(Entry::state, Entry::held)
                .containsExactly(Entry.State.PLANNED, null);
        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::elsewhere)
                .containsExactly(Entry.State.PLANNED, false);
    }

    @Test
    void shouldAllowACommentDuringAPrivateTurnAndARequestedExplanationAfterAComment() {
        review("review-1", "A", open(P1, maya), open(P2, maya));
        String personal = Sessions.personal(ws, maya);

        assertThat(sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK))))
                .isInstanceOf(Done.class);
        assertThat(plans.take(ws, item, personal, "turn-1", List.of(key(P1, maya, Place.PRIVATE)), false))
                .isInstanceOfSatisfying(
                        Refused.class, refused -> assertThat(refused.reason()).isEqualTo(Reason.TOLD));
        assertThat(plans.take(ws, item, personal, "turn-1", List.of(key(P1, maya, Place.PRIVATE)), true))
                .isInstanceOf(Done.class);

        plans.take(ws, item, personal, "turn-2", List.of(key(P2, maya, Place.PRIVATE)), false);
        assertThat(sends.send(ws, item, tell("w3", n(), List.of(), key(P2, maya, Place.WORK))))
                .isInstanceOf(Done.class);
    }

    @Test
    void shouldOpenThePrivatePlaceAgainWhenTheTextOnTheWorkNeverCame() {
        review("review-1", "A", open(P1, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK)));
        assertThat(entry(P1, maya, Place.PRIVATE).elsewhere()).isTrue();

        sends.notAttempted(ws, item, "w1", "the tool was not reached");

        assertThat(entry(P1, maya, Place.PRIVATE))
                .extracting(Entry::state, Entry::elsewhere, Entry::reason)
                .containsExactly(Entry.State.PLANNED, false, null);
        assertThat(entry(P1, maya, Place.WORK).state()).isEqualTo(Entry.State.PLANNED);
    }

    @Test
    void shouldKeepASeriousProblemOnTheWorkWhenItIsToldInPrivate() {
        review("review-1", "A", PlanUpdates.serious(P1, Told.onWork(People.person(maya))));
        String personal = Sessions.personal(ws, maya);

        plans.take(ws, item, personal, "turn-1", List.of(key(P1, maya, Place.PRIVATE)), false);
        plans.spoken(ws, item, personal, "turn-1", "An answer.", null);

        assertThat(plans.picture(ws, item).problems())
                .extracting(Problem::serious)
                .containsExactly(true);
        assertThat(entry(P1, maya, Place.WORK).state()).isEqualTo(Entry.State.PLANNED);
        assertThat(sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK))))
                .isInstanceOf(Done.class);
    }

    @Test
    void shouldHoldBackUntilThePersonsDayAndStillSendWhatIsSerious() {
        review(
                "review-1",
                "A",
                open(P1, maya),
                PlanUpdates.serious(P2, Told.onWork(People.person(maya))),
                open(P3, jonas));
        String personal = Sessions.personal(ws, maya);
        long seen = n();
        Instant day = Instant.now().plus(3, ChronoUnit.DAYS);

        plans.quiet(ws, "quiet-1", personal, maya, day);

        assertThat(plans.quietUntil(ws, maya)).isCloseTo(day, within(1, ChronoUnit.MILLIS));
        // The news stops what was decided before she said it.
        assertThat(sends.send(ws, item, tell("w0", seen, List.of(), key(P2, maya, Place.WORK))))
                .isInstanceOfSatisfying(
                        Refused.class, refused -> assertThat(refused.reason()).isEqualTo(Reason.STALE));
        assertThat(sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK))))
                .isInstanceOfSatisfying(
                        Refused.class, refused -> assertThat(refused.reason()).isEqualTo(Reason.QUIET));
        assertThat(plans.take(ws, item, personal, "turn-1", List.of(key(P1, maya, Place.PRIVATE)), false))
                .isInstanceOfSatisfying(
                        Refused.class, refused -> assertThat(refused.reason()).isEqualTo(Reason.QUIET));
        assertThat(sends.send(ws, item, tell("w2", n(), List.of(), key(P2, maya, Place.WORK))))
                .isInstanceOf(Done.class);
        // The shared session may leave out a serious finding, with a reason.
        sends.notAttempted(ws, item, "w2", "the tool was not reached");
        assertThat(plans.leave(ws, item, work, key(P2, maya, Place.WORK), "not now", null))
                .isInstanceOfSatisfying(
                        Refused.class, refused -> assertThat(refused.reason()).isEqualTo(Reason.NO_REASON));
        assertThat(plans.leave(
                        ws,
                        item,
                        work,
                        key(P2, maya, Place.WORK),
                        "said in the thread above",
                        Entry.Because.SAID_THERE))
                .isInstanceOf(Done.class);
        assertThat(entry(P2, maya, Place.WORK).because()).isEqualTo(Entry.Because.SAID_THERE);
        assertThat(sends.send(ws, item, tell("w3", n(), List.of(), key(P3, jonas, Place.WORK))))
                .isInstanceOf(Done.class);

        long before = n();
        assertThat(wokenBy(() -> plans.quiet(ws, "quiet-2", personal, maya, null)))
                .as("recurring feedback can wait for the end of the quiet time")
                .contains(personal);

        assertThat(n()).isGreaterThan(before);
        assertThat(plans.quietUntil(ws, maya)).isNull();
        assertThat(sends.send(ws, item, tell("w4", n(), List.of(), key(P1, maya, Place.WORK))))
                .isInstanceOf(Done.class);
    }

    @Test
    void shouldEndAQuietTimeWhenItsDayHasCome() {
        review("review-1", "A", open(P1, maya));
        plans.quiet(
                ws, "quiet-1", Sessions.personal(ws, maya), maya, Instant.now().minus(1, ChronoUnit.MINUTES));
        long before = n();

        // A quiet time whose day has come holds nothing back, also before the clock has run.
        assertThat(plans.quietUntil(ws, maya)).isNull();
        QuietClock clock = new QuietClock(plans, Clock.systemUTC());
        assertThat(wokenBy(() -> assertThat(clock.end(Instant.now())).isEqualTo(1)))
                .contains(Sessions.personal(ws, maya));

        assertThat(n()).isEqualTo(before + 1);
        assertThat(clock.end(Instant.now())).isZero();
        assertThat(sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK))))
                .isInstanceOf(Done.class);
    }

    @Test
    void shouldKeepALongerQuietTimeThatThePersonSetWhileTheClockRan() {
        review("review-1", "A", open(P1, maya));
        String personal = Sessions.personal(ws, maya);
        plans.quiet(ws, "quiet-1", personal, maya, Instant.now().minus(1, ChronoUnit.MINUTES));
        List<ItemPlans.Over> read = plans.quietTimesOver(ws, Instant.now());
        plans.quiet(ws, "quiet-2", personal, maya, Instant.now().plus(3, ChronoUnit.DAYS));

        assertThat(read)
                .singleElement()
                .satisfies(over ->
                        assertThat(plans.endQuietTime(over, Instant.now())).isFalse());

        assertThat(plans.quietUntil(ws, maya)).isNotNull();
    }

    @Test
    void shouldSaveNothingWhenTheTextIsNotAboutAnEntryThatItClaims() {
        review(
                "review-1",
                "A",
                PlanUpdates.said(P1, List.of("nightly"), Told.onWork(People.person(maya))),
                PlanUpdates.said(
                        P2,
                        List.of(new Where("src/csv.ts", 5, null)),
                        List.of("toCsv"),
                        Told.onWork(People.person(maya))));
        List<EntryKey> both = List.of(key(P1, maya, Place.WORK), key(P2, maya, Place.WORK));
        String text = "What does `nightly()` do if the upload fails?";

        assertThat(sends.send(
                        ws,
                        item,
                        new Send(
                                "w1",
                                work,
                                Intent.Kind.TELL,
                                both,
                                List.of(),
                                n(),
                                text,
                                List.of(),
                                Map.of(),
                                Set.of())))
                .isInstanceOfSatisfying(
                        Refused.class, refused -> assertThat(refused.reason()).isEqualTo(Reason.NOT_IN_TEXT));

        assertThat(plans.picture(ws, item).entries()).extracting(Entry::state).containsOnly(Entry.State.PLANNED);
        assertThat(plans.picture(ws, item).problems())
                .extracting(Problem::where, Problem::names)
                .containsExactly(
                        tuple(List.of(), List.of("nightly")),
                        tuple(List.of(new Where("src/csv.ts", 5, null)), List.of("toCsv")));
        // The same key with a text that stands at the second problem's line is a new send.
        Where anchor = new Where("src/csv.ts", 5, null);
        assertThat(sends.send(
                        ws,
                        item,
                        new Send(
                                "w1",
                                work,
                                Intent.Kind.TELL,
                                both,
                                List.of(),
                                n(),
                                text,
                                List.of(new ItemSends.Note(text, anchor)),
                                Map.of(),
                                Set.of())))
                .isInstanceOf(Done.class);
    }

    @Test
    void shouldKeepAPrivatePointOpenInBothPlacesWhenTheAnswerIsNotAboutIt() {
        review(
                "review-1",
                "A",
                PlanUpdates.said(P1, List.of("nightly"), Told.onWork(People.person(maya))),
                PlanUpdates.said(P2, List.of("toCsv"), Told.onWork(People.person(maya))));
        String personal = Sessions.personal(ws, maya);
        plans.take(
                ws,
                item,
                personal,
                "turn-1",
                List.of(key(P1, maya, Place.PRIVATE), key(P2, maya, Place.PRIVATE)),
                false);

        plans.spoken(ws, item, personal, "turn-1", "What does `nightly` do if the upload fails?", null);

        assertThat(entry(P1, maya, Place.PRIVATE).state()).isEqualTo(Entry.State.SAID);
        assertThat(entry(P2, maya, Place.PRIVATE))
                .extracting(Entry::state, Entry::reason)
                .containsExactly(Entry.State.PLANNED, "the answer was not about it");
        assertThat(entry(P2, maya, Place.WORK).state()).isEqualTo(Entry.State.PLANNED);
        assertThat(plans.held(ws, item, personal)).isEmpty();
        // A correction is owed in words that no name can prove, and it is not said again.
        plans.disputeDecided(ws, item, UUID.randomUUID(), List.of(PlanUpdates.gone(P1, Became.WITHDRAWN)));
        plans.take(ws, item, personal, "turn-2", List.of(key(P1, maya, Place.PRIVATE)), false);
        plans.spoken(ws, item, personal, "turn-2", "I was wrong about that.", null);
        assertThat(entry(P1, maya, Place.PRIVATE))
                .extracting(Entry::state, Entry::owes, Entry::tookBack)
                .containsExactly(Entry.State.SAID, false, true);
    }

    @Test
    void shouldCloseWhatOnlyAnEndedMentorCouldTell() {
        review("review-1", "A", open(P1, maya));
        String personal = Sessions.personal(ws, maya);
        plans.take(ws, item, personal, "turn-1", List.of(key(P1, maya, Place.PRIVATE)), false);

        long ended = plans.ended(ws, item, personal);

        assertThat(plans.ended(ws, item, personal)).isEqualTo(ended);
        assertThat(entry(P1, maya, Place.PRIVATE))
                .extracting(Entry::state, Entry::held, Entry::reason)
                .containsExactly(Entry.State.CLOSED, null, "the personal session ended");
        review("review-2", "A", open(P1, maya), open(P2, maya));
        assertThat(entry(P2, maya, Place.PRIVATE).state()).isEqualTo(Entry.State.CLOSED);
        assertThat(entry(P2, maya, Place.WORK).state()).isEqualTo(Entry.State.PLANNED);
    }

    @Test
    void shouldRemoveTheWordsOfSessionsFromThePlansOfOneWorkspaceAndKeepTheirDecisions() {
        review("review-1", "A", open(P1, maya));
        plans.leave(ws, item, work, key(P1, maya, Place.WORK), "Copied from the thread", Entry.Because.SAID_THERE);

        words.forget(ws + 1);
        assertThat(entry(P1, maya, Place.WORK).reason()).isEqualTo("Copied from the thread");
        words.forget(ws);

        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::reason, Entry::because)
                .containsExactly(Entry.State.CLOSED, null, Entry.Because.SAID_THERE);
    }

    /** Only the person can bring it up in private, and a turn about something else can name it. */
    @Test
    void shouldTellSomethingDoneWellInPrivateOnlyInAnAnswerOrBesideAnotherPoint() {
        String personal = Sessions.personal(ws, maya);
        EntryKey strength = key(P1, maya, Place.PRIVATE);

        assertThat(wokenBy(() -> review("review-1", "A", strength(maya)))).containsExactly(work);
        assertThat(plans.take(ws, item, personal, "turn-1", List.of(strength), false))
                .isInstanceOfSatisfying(
                        Refused.class, refused -> assertThat(refused.reason()).isEqualTo(Reason.NOT_ALLOWED));
        assertThat(entry(P1, maya, Place.PRIVATE).state()).isEqualTo(Entry.State.PLANNED);

        assertThat(plans.take(ws, item, personal, "turn-2", List.of(strength), true))
                .isInstanceOf(Done.class);
        plans.spoken(ws, item, personal, "turn-2", null, null);
        review("review-2", "A", open(P2, maya));
        assertThat(plans.take(ws, item, personal, "turn-3", List.of(strength, key(P2, maya, Place.PRIVATE)), false))
                .isInstanceOf(Done.class);
    }

    @Test
    void shouldTellSomethingDoneWellOnTheWorkOnlyBesideAnotherPoint() {
        review("review-1", "A", strength(maya));
        assertThat(sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK))))
                .isInstanceOfSatisfying(
                        Refused.class, refused -> assertThat(refused.reason()).isEqualTo(Reason.NOT_ALLOWED));
        assertThat(entry(P1, maya, Place.WORK).state()).isEqualTo(Entry.State.PLANNED);

        review("review-2", "A", open(P2, maya));
        assertThat(sends.send(
                        ws, item, tell("w2", n(), List.of(), key(P1, maya, Place.WORK), key(P2, maya, Place.WORK))))
                .isInstanceOf(Done.class);
    }

    @Test
    void shouldCorrectSomethingDoneWellOnlyWhenItWasToldAndNeverRight() {
        review("review-1", "A", strength(maya), open(P2, maya), strength(P3, maya));
        sends.send(ws, item, tell("w1", n(), List.of(), key(P1, maya, Place.WORK), key(P2, maya, Place.WORK)));
        sends.attempt(ws, item, "w1");
        sends.receipt(ws, item, "w1", "comment-9", List.of());

        review("review-2", "B", PlanUpdates.gone(P1, Became.LAPSED), PlanUpdates.gone(P3, Became.WITHDRAWN));
        assertThat(entry(P1, maya, Place.WORK).owes()).as("it was right then").isFalse();
        assertThat(entry(P3, maya, Place.WORK))
                .as("nobody was told")
                .extracting(Entry::state, Entry::owes)
                .containsExactly(Entry.State.CLOSED, false);

        review("review-3", "C", strength(P3, maya));
        assertThat(entry(P3, maya, Place.WORK).state())
                .as("seen again, it is no news")
                .isEqualTo(Entry.State.CLOSED);

        plans.disputeDecided(ws, item, UUID.randomUUID(), List.of(PlanUpdates.gone(P1, Became.WITHDRAWN)));
        assertThat(entry(P1, maya, Place.WORK).owes()).as("it was never right").isTrue();
    }

    @Test
    void shouldLetTheWriterOfAPlaceLeaveAProblemOutThere() {
        review("review-1", "A", open(P1, maya));

        assertThat(plans.leave(ws, item, Sessions.personal(ws, maya), key(P1, maya, Place.WORK), "", null))
                .isInstanceOfSatisfying(
                        Refused.class, refused -> assertThat(refused.reason()).isEqualTo(Reason.NOT_YOURS));
        assertThat(plans.leave(ws, item, work, key(P1, maya, Place.WORK), " ", null))
                .isInstanceOfSatisfying(
                        Refused.class, refused -> assertThat(refused.reason()).isEqualTo(Reason.NO_REASON));
        assertThat(entry(P1, maya, Place.WORK).state()).isEqualTo(Entry.State.PLANNED);
        assertThat(plans.leave(ws, item, work, key(P1, maya, Place.WORK), "already fixed in the next commit", null))
                .isInstanceOf(Done.class);

        assertThat(entry(P1, maya, Place.WORK))
                .extracting(Entry::state, Entry::reason)
                .containsExactly(Entry.State.CLOSED, "already fixed in the next commit");
        assertThat(entry(P1, maya, Place.PRIVATE).state()).isEqualTo(Entry.State.PLANNED);
    }

    @Test
    void shouldGiveTheEntryToOneOfTwoSendsAtTheSameTime() throws Exception {
        review("review-1", "A", open(P1, maya));
        long seen = n();
        CountDownLatch start = new CountDownLatch(1);
        List<CompletableFuture<Answer<Intent>>> tries = List.of("w1", "w2").stream()
                .map(key -> CompletableFuture.supplyAsync(OrganizationJobs.captureSupplier(() -> {
                    try {
                        start.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return sends.send(ws, item, tell(key, seen, List.of(), key(P1, maya, Place.WORK)));
                })))
                .toList();
        start.countDown();

        List<Answer<Intent>> answers =
                List.of(tries.get(0).get(30, TimeUnit.SECONDS), tries.get(1).get(30, TimeUnit.SECONDS));

        assertThat(answers).filteredOn(Done.class::isInstance).hasSize(1);
        assertThat(answers).filteredOn(Refused.class::isInstance).hasSize(1);
    }

    @Test
    void shouldJoinTheTransactionOfItsCaller() {
        assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                    review("review-1", "A", open(P1, maya));
                    throw new IllegalStateException("the caller's step fails");
                }))
                .isInstanceOf(IllegalStateException.class);

        assertThat(plans.picture(ws, item).entries()).isEmpty();
        assertThat(n()).isZero();
    }

    @Test
    void shouldRefuseAnItemOfAnotherWorkspace() {
        Workspace other =
                createWorkspace("plan-other", "Other", "plan-other-org", AccountType.ORG, persistUser("plan-other"));

        assertThatThrownBy(() -> plans.reply(other.getId(), item, "reply-1", "t1"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(plans.picture(other.getId(), item).entries()).isEmpty();
    }

    private List<String> wokenBy(Runnable step) {
        int before = woken().size();
        step.run();
        List<String> all = woken();
        return all.subList(before, all.size());
    }

    private List<String> woken() {
        return recorder.of(SessionWoken.class, SessionWoken::workspaceId, ws).stream()
                .map(SessionWoken::session)
                .toList();
    }

    private void review(String id, String revision, Update... updates) {
        plans.reviewCompleted(ws, item, UUID.randomUUID(), id, revision, List.of(updates));
    }

    private static Update open(UUID problem, long person) {
        return PlanUpdates.said(problem, Told.onWork(People.person(person)));
    }

    private static Update strength(long person) {
        return strength(P1, person);
    }

    private static Update strength(UUID finding, long person) {
        return PlanUpdates.strength(finding, Told.onWork(People.person(person)));
    }

    private Send tell(String key, long seen, List<String> dependsOn, EntryKey... covers) {
        // These problems have no place and no name, so the sender names the words that tell each entry.
        Map<EntryKey, String> words = new LinkedHashMap<>();
        for (EntryKey one : covers) {
            words.put(one, "about " + one.text());
        }
        return new Send(
                key,
                work,
                Intent.Kind.TELL,
                List.of(covers),
                dependsOn,
                seen,
                String.join(" ", words.values()),
                List.of(),
                words,
                Set.of());
    }

    private static EntryKey key(UUID problem, long person, Place place) {
        return new EntryKey(problem, People.person(person), place);
    }

    /** The shared session has read the news of the item up to this number. */
    private void read(long upTo) {
        transactions.executeWithoutResult(_ -> {
            owners.ofWorkspaceJob(ws);
            reads.read(ws, work, item, upTo);
        });
    }

    private long n() {
        return plans.picture(ws, item).n();
    }

    private Entry entry(UUID problem, long person, Place place) {
        EntryKey key = key(problem, person, place);
        return plans.picture(ws, item).entries().stream()
                .filter(entry -> entry.key().equals(key))
                .findFirst()
                .orElseThrow();
    }

    private static List<String> newsIds(Refused<?> refused) {
        return refused.news().stream().map(News::id).toList();
    }

    private static List<String> newsWhat(Refused<?> refused) {
        return refused.news().stream().map(News::what).toList();
    }

    private long newItem(long workspaceId, long nativeId) {
        var selectedKind = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
        return WorkFixtures.supply(
                        workspaceId,
                        WorkFixtures.active(workspaceId, selectedKind),
                        selectedKind,
                        Long.toString(nativeId),
                        null)
                .itemId();
    }
}
