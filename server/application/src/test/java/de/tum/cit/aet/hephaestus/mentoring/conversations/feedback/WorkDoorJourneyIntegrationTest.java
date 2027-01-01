package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionOutcome;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionReceipts.Receipt;
import de.tum.cit.aet.hephaestus.context.commands.declared.StampIntegration;
import de.tum.cit.aet.hephaestus.context.commands.declared.StampIntegration.StampTool;
import de.tum.cit.aet.hephaestus.context.commands.spi.ActionTargets;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.quillroom.QuillroomStore;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.mentoring.adapter.privacy.FeedbackPlanPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.PointsOnWork.Points;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackPlanDTO.Removal;
import de.tum.cit.aet.hephaestus.mentoring.conversations.provenance.ProvenanceVerifier;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentoring.together.Answer;
import de.tum.cit.aet.hephaestus.mentoring.together.Entry;
import de.tum.cit.aet.hephaestus.mentoring.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemPlans.ProblemUpdate;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.mentoring.together.News;
import de.tum.cit.aet.hephaestus.mentoring.together.People;
import de.tum.cit.aet.hephaestus.mentoring.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.together.Sessions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceLifecycleService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspacePurgeBlockedException;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStillRemoving;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * A decision of a shared session goes through the plan, the outbox, the tool and the receipt, and the plan ends it. The
 * tool is {@link StampIntegration}. Only the question whether a point may be written has a fixed answer.
 */
class WorkDoorJourneyIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String SLUG = "door";
    private static final String TEXT = "The upload has no error path.";
    /** The read by which a purge learns of a started write. */
    private static final String STARTED_WRITES = "AND write_started_at IS NOT NULL AND ended_at IS NULL";
    /** Each step on a plan reads this row first, and holds it until its end. */
    private static final String PLAN_LOCK = "item_news_head";

    @MockitoBean
    private PointsOnWork points;

    @Autowired
    private WorkDoor door;

    @Autowired
    private ProvenanceVerifier provenance;

    @Autowired
    private ItemPlans plans;

    @Autowired
    private ItemSends sends;

    @Autowired
    private AuthorRemovals removals;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private StampTool tool;

    @Autowired
    private Widgets widgets;

    @Autowired
    private FeedbackPlanPersonDataCatalog catalog;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private MeetingTransactions meetings;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Autowired
    private OutlineDocumentRepository outlineDocuments;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ItemIndexService items;

    private long ws;
    private long author;
    private long item;
    private long connection;
    private EntryKey entry;

    /** Where the items of the test are in the tool. */
    static final class Widgets implements ActionTargets {
        private volatile @Nullable Long connection;

        @Override
        public Optional<Address> address(long workspaceId, long itemId) {
            Long active = connection;
            return active == null
                    ? Optional.empty()
                    : Optional.of(new Address(StampIntegration.TOOL, active, StampIntegration.WIDGET, "widget-1"));
        }

        @Override
        public Optional<Located> locate(long workspaceId, long connectionId, String kind, String item) {
            return Optional.empty();
        }
    }

    @TestConfiguration
    static class Config {
        @Bean
        Widgets widgets() {
            return new Widgets();
        }

        /** A workspace with a connection can be purged only when the tool has an owner of its rows. */
        @Bean
        QuillroomStore quillroomStore() {
            return new QuillroomStore();
        }
    }

    @BeforeEach
    void setUp() {
        SilentModeRows.turnOff(fixtureSql);
        tool.reset();
        when(points.hold(anyLong(), any())).thenReturn(new Points(Map.of(), Map.of()));
        when(points.read(anyLong(), any())).thenReturn(new Points(Map.of(), Map.of()));
        ProviderUser person = persistUser("door-author");
        author = accountId(person);
        ws = createWorkspace(SLUG, "Door", "door-org", AccountType.ORG, person).getId();
        connection = Objects.requireNonNull(
                connections.saveAndFlush(StampIntegration.connection(ws)).getId());
        widgets.connection = connection;
        // A submitted board has no tool, so the door itself addresses and queues its comments.
        long board = BoardRows.board(ws);
        items.submit(ws, new ItemKind(ItemKind.CAPTURED_BOARD), board);
        item = items.findSubmission(ws, ItemKind.CAPTURED_BOARD, board)
                .orElseThrow()
                .itemId();
        entry = new EntryKey(UUID.randomUUID(), People.person(author), Place.WORK);
        plans.reviewCompleted(
                ws,
                item,
                "review-1",
                "A",
                List.of(new ProblemUpdate(entry.problem(), List.of(entry.person()), true, false, false, null, null)));
    }

    @Test
    void shouldSayTheEntryFromTheReceiptAndSendOnceWhenTheAnswerOfTheToolWasLost() {
        tool.losesAnswer = true;
        assertThat(say("w1")).isInstanceOf(Answer.Done.class);
        assertThat(tool.writes).as("a decision only saves").hasValue(0);

        assertThat(run()).containsInstanceOf(ActionResult.Reread.class);
        assertThat(entry().state()).isEqualTo(Entry.State.SAYING);

        assertThat(run()).containsInstanceOf(ActionResult.Done.class);

        assertThat(entry()).extracting(Entry::state, Entry::receipt).containsExactly(Entry.State.SAID, "stamp-1");
        assertThat(intent("w1").state()).isEqualTo(Intent.State.CONFIRMED);
        assertThat(tool.records)
                .singleElement()
                .satisfies(record -> assertThat(provenance.verify(record)).hasValueSatisfying(signed -> {
                    assertThat(signed.marks(TEXT)).isTrue();
                    assertThat(signed.model()).isEqualTo("writer-1");
                }));
        assertThat(say("w1")).as("the same key is the same send").isInstanceOf(Answer.Done.class);
        assertThat(say("w2")).isInstanceOf(Answer.Refused.class);
        assertThat(run()).isEmpty();
        assertThat(tool.writes).hasValue(1);
    }

    /** The erasure deletes the send, so an administrator needs the place of the comment before that. */
    @Test
    void shouldNameThePlaceOfAConfirmedCommentWhenItsPersonIsErased() {
        say("w1");
        assertThat(run()).containsInstanceOf(ActionResult.Done.class);

        // The tool has no address for this widget, so the place is the tool and the ID that it gave to the comment.
        assertThat(placesOutside()).containsExactly(new ExternalDelivery(ws, StampIntegration.TOOL + " stamp-1"));
    }

    /** The workspace switched the removal off for sessions, and new code arrives. Neither stops the author's wish. */
    @Test
    void shouldRemoveTheCommentOnceWhenTheAuthorAsksForIt() {
        say("w1");
        run();
        assertThat(removal()).isEqualTo(Removal.AVAILABLE);

        ask();
        ask();
        assertThat(removal()).isEqualTo(Removal.ASKED);
        plans.push(ws, item, "push-1", "B");
        long asked = plans.picture(ws, item).n();

        assertThat(run()).containsInstanceOf(ActionResult.Done.class);
        assertThat(run()).as("two requests are one removal").isEmpty();

        assertThat(tool.stamps).isEmpty();
        assertThat(removal()).isEqualTo(Removal.REMOVED);
        assertThat(entry()).extracting(Entry::state, Entry::tookBack).containsExactly(Entry.State.SAID, true);
        assertThat(plans.since(ws, item, Sessions.shared(item), asked))
                .as("the shared session reads it")
                .extracting(News::what)
                .containsExactly("removed: the comment that the author wants removed");
        assertThat(say("w2")).as("nobody says it again").isInstanceOf(Answer.Refused.class);
        ask();
        assertThat(run()).isEmpty();
        assertThat(placesOutside()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRemoveTheCommentOnlyAfterTheHoldOnSendsEnds(boolean emergencyStop) {
        say("w1");
        run();
        hold(emergencyStop, true);
        try {
            ask();
            assertThat(removal()).isEqualTo(Removal.HELD);
            run();
            assertThat(tool.stamps).hasSize(1);
        } finally {
            hold(emergencyStop, false);
        }
        assertThat(removal()).isEqualTo(Removal.ASKED);

        run();

        assertThat(tool.stamps).isEmpty();
        assertThat(removal()).isEqualTo(Removal.REMOVED);
    }

    private void hold(boolean emergencyStop, boolean on) {
        if (!emergencyStop) SilentModeRows.set(fixtureSql, on);
        else fixtureRows.update("""
                    INSERT INTO emergency_stop (id, engaged, stopped_at) VALUES (1, ?, CASE WHEN ? THEN now() END)
                    ON CONFLICT (id) DO UPDATE SET engaged = EXCLUDED.engaged, stopped_at = EXCLUDED.stopped_at
                    """, on, on);
    }

    @Test
    void shouldTryTheRemovalAgainWhenTheAuthorAsksAfterAFailedOne() {
        say("w1");
        run();
        ask();
        tool.forbid("The tool is read only now.");
        run();
        assertThat(removal()).isEqualTo(Removal.FAILED);
        assertThat(entry()).extracting(Entry::state, Entry::tookBack).containsExactly(Entry.State.SAID, false);
        assertThat(tool.stamps).hasSize(1);

        tool.forbid(null);
        ask();
        assertThat(run()).containsInstanceOf(ActionResult.Done.class);

        assertThat(tool.stamps).isEmpty();
        assertThat(removal()).isEqualTo(Removal.REMOVED);
    }

    /** The comment is still there, so the answer yes means that the removal did not happen. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldAskAPersonWhetherTheCommentIsThereWhenNobodyCanProveTheRemoval(boolean there) {
        say("w1");
        run();
        ask();
        String removal = Objects.requireNonNull(entry().held());
        sends.attempt(ws, item, removal);
        sends.uncertain(ws, item, removal);

        sends.settle(ws, item, removal, author, there);

        assertThat(removal()).isEqualTo(there ? Removal.FAILED : Removal.REMOVED);
    }

    /** The shared session and the author want the same comment off the work at the same time. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLetOneOfTheSessionAndTheAuthorRemoveTheComment(boolean authorFirst) {
        say("w1");
        run();
        plans.checkChanged(ws, item, "look-1", entry.problem(), ItemPlans.Look.WITHDRAWN);
        long n = plans.picture(ws, item).n();
        Supplier<Boolean> session = () -> sends.send(
                        ws,
                        item,
                        new Send(
                                "w2",
                                Sessions.shared(item),
                                Intent.Kind.TAKE_BACK,
                                List.of(entry),
                                List.of(),
                                n,
                                "",
                                List.of(),
                                Map.of(),
                                Set.of()))
                instanceof Answer.Done;
        Supplier<Boolean> wish = () -> {
            try {
                ask();
                return true;
            } catch (ResponseStatusException refused) {
                return false;
            }
        };

        var met = meetings.meet(
                Tx.stopping(authorFirst ? wish : session, PLAN_LOCK), Tx.running(authorFirst ? session : wish));

        assertThat(met.secondWaited()).isTrue();
        assertThat(List.of(met.first(), met.second())).containsExactly(true, false);
        assertThat(entry().state()).isEqualTo(Entry.State.SAYING);
    }

    @Test
    void shouldHoldTheEntryAndSendNothingAgainWhenNobodyCanProveTheWrite() {
        tool.losesAnswer = true;
        say("w1");
        run();
        tool.stamps.clear();

        while (run().isPresent()) {}

        assertThat(intent("w1").state()).isEqualTo(Intent.State.UNCERTAIN);
        assertThat(entry())
                .extracting(Entry::state, Entry::held, Entry::unsure)
                .containsExactly(Entry.State.SAYING, "w1", true);
        assertThat(say("w1")).isInstanceOf(Answer.Done.class);
        assertThat(say("w2")).isInstanceOf(Answer.Refused.class);
        assertThat(run()).isEmpty();
        assertThat(tool.writes).hasValue(1);
    }

    /** The comment tells the author, and it can show what a colleague wrote. Nothing on the work says whose erasure it is. */
    @Test
    void shouldTakeBackACommentThatRestsOnAnErasedColleagueAndKeepWhatTheAuthorWasTold() {
        var colleague = restsOnAColleague("door-colleague-resting");
        long before = plans.picture(ws, item).n();

        prepareErasure(colleague);
        prepareErasure(colleague);
        assertThatThrownBy(() -> eraseResting(colleague))
                .as("the tool still shows the comment")
                .isInstanceOf(PersonDataStillRemoving.class);
        assertThat(run()).containsInstanceOf(ActionResult.Done.class);
        assertThat(run()).as("two passes are one removal").isEmpty();

        assertThat(tool.stamps).isEmpty();
        assertThat(entry()).extracting(Entry::state, Entry::tookBack).containsExactly(Entry.State.SAID, true);
        assertThat(plans.since(ws, item, Sessions.shared(item), before))
                .extracting(News::what)
                .containsExactly("removed: the comment that must go");
        assertThat(restingPlaces(colleague)).isEmpty();
        assertThat(eraseResting(colleague)).isEqualTo(1);
        assertThat(restingRows(colleague).rows()).isEmpty();
        assertThat(intent("w1").state()).isEqualTo(Intent.State.CONFIRMED);
    }

    /** The erasure deletes the message in a later step, so the comment must name the person before that. */
    @Test
    void shouldTakeBackACommentOnlyWhenItsSenderHadReadWorkOfThePerson() {
        long account = accountId(persistUser("door-colleague-read"));
        var colleague = new PersonScope(account, List.of(), List.of());
        long channel = WorkFixtures.active(ws, ThreadEvents.THREAD);
        var slack = new SlackThreadTestSupport(jdbc, channel);
        slack.seedChannel(ws, "T1", "C1", "ACTIVE");
        long others = slack.seedThread(ws, "C1", "1795680000.000000", "1795680000.000000", 1, "{}")
                .itemId();
        long theirs = slack.seedThread(ws, "C1", "1795680900.000001", "1795680900.000001", 1, "{" + account + "}")
                .itemId();
        jdbc.update("""
                INSERT INTO slack.message
                    (workspace_id,connection_id,slack_team_id,slack_channel_id,slack_ts,author_account_id,text)
                VALUES (?,?,'T1','C1','1795680900.000001',?,'Own message')
                """, ws, channel, account);
        say("w1");
        assertThat(run()).containsInstanceOf(ActionResult.Done.class);

        senderHadLookedAt(others);
        prepareErasure(colleague);
        assertThat(restingRows(colleague).rows()).isEmpty();
        assertThat(run()).isEmpty();
        assertThat(tool.stamps).hasSize(1);

        senderHadLookedAt(theirs);
        prepareErasure(colleague);
        jdbc.update("DELETE FROM slack.message WHERE author_account_id=?", account);
        assertThat(run()).containsInstanceOf(ActionResult.Done.class);
        assertThat(tool.stamps).isEmpty();
        assertThat(eraseResting(colleague)).isEqualTo(1);
    }

    /** The preparation has no transaction of its own, and the rows of a document open only inside their workspace. */
    @Test
    void shouldNameThePersonOnACommentWhoseSenderHadReadTheirDocument() {
        var document = OutlineTestFixtures.document(
                outlineDocuments,
                OutlineTestFixtures.connection(
                        connections, workspaceRepository.findById(ws).orElseThrow()));
        var colleague = new PersonScope(
                accountId(persistUser("door-colleague-document")),
                List.of(),
                List.of(),
                List.of(),
                List.of(Objects.requireNonNull(document.getId())),
                List.of());
        say("w1");
        assertThat(run()).containsInstanceOf(ActionResult.Done.class);
        senderHadLookedAt(Objects.requireNonNull(document.getItemId()));

        assertThat(restingRows(colleague).rows()).hasSize(1);
        prepareErasure(colleague);

        jdbc.update("DELETE FROM outline.document WHERE id=?", document.getId());
        assertThat(restingRows(colleague).rows())
                .as("the comment names the person, also after their document is gone")
                .hasSize(1);
    }

    private void senderHadLookedAt(long read) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE send_intent SET looked=ARRAY[?] WHERE item_id=? AND intent_key='w1'",
                        Looked.item(read),
                        item);
    }

    /** The tool refuses. An administrator gets the place, and no words and no reason. */
    @Test
    void shouldGiveThePlaceOfARestingCommentThatCouldNotBeTakenBack() {
        var colleague = restsOnAColleague("door-colleague-stuck");
        tool.forbid("The tool is read only now.");

        prepareErasure(colleague);
        run();

        assertThat(restingPlaces(colleague))
                .containsExactly(new ExternalDelivery(ws, StampIntegration.TOOL + " stamp-1"));
        assertThat(eraseResting(colleague))
                .as("the administrator has seen this selection")
                .isEqualTo(1);
        assertThat(tool.stamps).hasSize(1);
    }

    /** A pass that began before the removal failed did not show the place to anybody. */
    @Test
    void shouldStopWhenTheRemovalFailedAfterTheSelection() {
        var colleague = restsOnAColleague("door-colleague-late");
        tool.forbid("The tool is read only now.");
        var before = restingRows(colleague);
        prepareErasure(colleague);
        run();

        assertThatThrownBy(() -> resting(colleague, (store, _) -> store.erase(before, colleague)))
                .isInstanceOf(PersonDataSelectionIncomplete.class);
    }

    /** Says w1 to the author. As the evidence of its Finding says, it can show words of the returned person. */
    private PersonScope restsOnAColleague(String login) {
        long colleague = accountId(persistUser(login));
        say("w1");
        assertThat(run()).containsInstanceOf(ActionResult.Done.class);
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE send_intent SET writer_account_ids=ARRAY[?]::bigint[] WHERE item_id=? AND intent_key='w1'",
                        colleague,
                        item);
        return new PersonScope(colleague, List.of(), List.of());
    }

    /** Each pass of an erasure prepares outside a transaction, before its steps. */
    private void prepareErasure(PersonScope person) {
        store("resting_comment").prepareErasure(restingRows(person), person);
    }

    private long eraseResting(PersonScope person) {
        return resting(person, (store, selected) -> store.erase(selected, person));
    }

    private PersonDataSelection restingRows(PersonScope person) {
        return resting(person, (_, selected) -> selected);
    }

    private List<ExternalDelivery> restingPlaces(PersonScope person) {
        return resting(person, (store, selected) -> store.externalDeliveries(selected));
    }

    private <T> T resting(PersonScope person, BiFunction<PersonDataContributor, PersonDataSelection, T> read) {
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofJob(Objects.requireNonNull(person.accountId()));
            var store = store("resting_comment");
            return read.apply(store, store.select(person));
        }));
    }

    @Test
    void shouldSendNothingAndFreeTheEntryWhenTheWorkChangedAfterTheDecision() {
        say("w1");
        plans.push(ws, item, "push-1", "B");

        assertThat(run()).isPresent();

        assertThat(tool.writes).hasValue(0);
        assertThat(intent("w1").state()).isEqualTo(Intent.State.NOT_ATTEMPTED);
        assertThat(entry()).extracting(Entry::state, Entry::held).containsExactly(Entry.State.PLANNED, null);
    }

    @Test
    void shouldCountACommentWithoutAnAnswerAndDeleteTheWorkspace() {
        tool.losesAnswer = true;
        say("w1");
        assertThat(run()).containsInstanceOf(ActionResult.Reread.class);

        lifecycle.purgeWorkspace("door");

        assertThat(actionsLeft()).isZero();
        assertThat(unsettledComments()).isEqualTo(1);
        assertThat(run()).isEmpty();
        assertThat(tool.writes).hasValue(1);
    }

    /** The look finds the comment, so nothing stays unsettled. What never started is not sent on the way. */
    @Test
    void shouldLookForTheCommentBeforeTheWorkspaceIsDeleted() {
        tool.losesAnswer = true;
        say("w1");
        assertThat(run()).containsInstanceOf(ActionResult.Reread.class);
        say("w2");
        var workspace = workspaceRepository.findById(ws).orElseThrow();

        assertThat(lifecycle.purgeWorkspace(
                        WorkspaceContext.fromWorkspace(workspace, Set.of(), null), ownerOf(workspace)))
                .isTrue();

        assertThat(actionsLeft()).isZero();
        assertThat(unsettledComments()).isNull();
        assertThat(tool.writes).hasValue(1);
    }

    private @Nullable Integer unsettledComments() {
        return PostgreSQLTestContainer.ownerJdbc()
                .queryForObject(
                        "SELECT CAST(CAST(new_value AS jsonb) ->> 'unsettledComments' AS integer) FROM config_audit_event"
                                + " WHERE workspace_id = ? AND CAST(new_value AS jsonb) ->> 'status' = 'PURGED'",
                        Integer.class,
                        ws);
    }

    @Test
    void shouldStartNoWriteAfterThePurgeReadWhichWritesStarted() {
        say("w1");

        var met = meetings.meet(
                Tx.stopping(() -> lifecycle.purgeWorkspace("door"), STARTED_WRITES), Tx.running(this::run));

        assertThat(met.secondWaited()).as("the start waits for the purge").isTrue();
        assertThat(tool.writes).hasValue(0);
        assertThat(actionsLeft()).isZero();
    }

    @Test
    void shouldRefuseThePurgeThatMeetsTheStartOfAWrite() {
        tool.losesAnswer = true;
        say("w1");
        var asked = new CountDownLatch(1);
        tool.whenWritten = () -> {
            try {
                assertThat(asked.await(30, TimeUnit.SECONDS)).isTrue();
            } catch (InterruptedException stopped) {
                throw new IllegalStateException(stopped);
            }
        };

        var met = meetings.meet(Tx.stopping(this::run, "UPDATE agent_action SET write_started_at"), Tx.running(() -> {
            try {
                return catchThrowable(() -> lifecycle.purgeWorkspace("door"));
            } finally {
                asked.countDown();
            }
        }));

        assertThat(met.secondWaited()).as("the purge waits for the start").isTrue();
        assertThat(met.second()).isInstanceOf(WorkspacePurgeBlockedException.class);
        assertThat(tool.writes).hasValue(1);
        assertThat(intent("w1").state()).isEqualTo(Intent.State.ATTEMPTING);
    }

    @Test
    void shouldDeleteAWaitingSendWithTheWorkspaceAndNeverSendIt() {
        say("w1");

        lifecycle.purgeWorkspace("door");

        assertThat(actionsLeft()).isZero();
        assertThat(run()).isEmpty();
        assertThat(tool.writes).hasValue(0);
    }

    private long actionsLeft() {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT (SELECT count(*) FROM agent_action WHERE workspace_id=?)"
                        + " + (SELECT count(*) FROM tool_action WHERE workspace_id=?)",
                Long.class,
                ws,
                ws));
    }

    /** The server stopped before the write, and the owner deleted the workspace meanwhile. Nobody can resume it. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldStartNoWriteAfterARestartWhenTheDeletionOfTheWorkspaceIsStored(boolean claimed) {
        say("w1");
        if (claimed)
            assertThat(fixtureRows.update("""
                    UPDATE agent_action SET state = 'EXECUTING', lease_epoch = lease_epoch + 1, attempts = attempts + 1,
                        leased_until = now() - interval '1 minute'
                    WHERE workspace_id = ? AND idempotency_key = ?
                    """, ws, "act:" + ws + ":w1")).isOne();
        fixtureRows.update("UPDATE workspace SET status = 'SUSPENDED', deletion_requested_at = now() WHERE id = ?", ws);
        String lane = "act:" + connection + ":" + StampIntegration.WIDGET + ":widget-1";
        ActionTestSupport.due(jdbc, lane);

        ActionTestSupport.runLane(context, ActionTestSupport.restarted(context), jdbc, lane);

        assertThat(tool.writes).hasValue(0);
        assertThat(intent("w1").state()).isEqualTo(Intent.State.NOT_ATTEMPTED);
        assertThat(lifecycle.finishStoppedDeletion(ws, Instant.now().plusSeconds(60)))
                .as("nothing uncertain holds the deletion")
                .isTrue();
    }

    @Test
    void shouldEndAWaitingCommentWithItsWorkspaceAndNeverSendIt() {
        say("w1");

        lifecycle.purgeWorkspace(SLUG);

        assertNothingIsLeftToSend();
        assertThat(tool.writes).hasValue(0);
    }

    /** Both looked at the send before either could decide. The second one waits, and then it changes nothing. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTheFirstOfTwoOppositeDecisions(boolean sentFirst) {
        unproven();

        var met = meetings.meet(Tx.stopping(settling(sentFirst), PLAN_LOCK), Tx.running(settling(!sentFirst)));

        assertThat(met.secondWaited()).isTrue();
        assertThat(intent("w1").state()).isEqualTo(sentFirst ? Intent.State.CONFIRMED : Intent.State.NOT_ATTEMPTED);
        assertThat(entry().state()).isEqualTo(sentFirst ? Entry.State.SAID : Entry.State.PLANNED);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTheReceiptThatArrivesWhileAPersonSaysThatNothingWasSent(boolean receiptFirst) {
        unproven();
        var receipt = Tx.stopping(this::ending, PLAN_LOCK);
        var decision = Tx.stopping(settling(false), PLAN_LOCK);

        var met = receiptFirst
                ? meetings.meet(receipt, Tx.running(settling(false)))
                : meetings.meet(decision, Tx.running(this::ending));

        assertThat(met.secondWaited()).isTrue();
        assertThat(intent("w1"))
                .extracting(Intent::state, Intent::receipt)
                .containsExactly(Intent.State.CONFIRMED, "stamp-9");
        assertThat(entry().state()).isEqualTo(receiptFirst ? Entry.State.SAID : Entry.State.PLANNED);
        // After the decision the entry is free, so the late comment is news that stops the next send.
        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForList("SELECT what FROM item_news WHERE item_id = ?", String.class, item)
                        .contains("sent after all"))
                .isEqualTo(!receiptFirst);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLetAnErasureAndAReceiptEndTheSameSend(boolean erasureFirst) {
        unproven();

        var met = erasureFirst
                ? meetings.meet(Tx.stopping(this::erase, "erase_person_plan_rows"), Tx.running(this::ending))
                : meetings.meet(Tx.stopping(this::ending, PLAN_LOCK), Tx.running(this::erase));

        assertThat(met.secondWaited()).isTrue();
        assertThat(sends.find(ws, "w1")).isEmpty();
        assertThat(tool.writes).hasValue(0);
    }

    /** The comment is about two people. The answer waits while one of them is erased, and it writes nothing of them back. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNotBringAnErasedPersonBackWithTheAnswerThatWaitedForTheErasure(boolean sent) {
        long colleague = accountId(persistUser("door-colleague"));
        var theirs = new EntryKey(UUID.randomUUID(), People.person(colleague), Place.WORK);
        plans.reviewCompleted(
                ws,
                item,
                "review-2",
                "A",
                List.of(new ProblemUpdate(theirs.problem(), List.of(theirs.person()), true, false, false, null, null)));
        assertThat(say("w1", entry, theirs)).isInstanceOf(Answer.Done.class);
        sends.attempt(ws, item, "w1");
        sends.uncertain(ws, item, "w1");

        var met = meetings.meet(
                Tx.stopping(() -> erase(colleague, "feedback_plan", "send_intent"), "erase_person_plan_rows"),
                Tx.running(settling(sent)));

        assertThat(met.secondWaited()).isTrue();
        assertThat(intent("w1"))
                .extracting(Intent::state, Intent::covers)
                .containsExactly(sent ? Intent.State.CONFIRMED : Intent.State.NOT_ATTEMPTED, List.of(entry));
        assertThat(plans.picture(ws, item).entries())
                .extracting(one -> one.key().person())
                .containsOnly(entry.person());
        assertThat(entry().state()).isEqualTo(sent ? Entry.State.SAID : Entry.State.PLANNED);
    }

    private void assertNothingIsLeftToSend() {
        for (String table : List.of("send_intent", "agent_action"))
            assertThat(PostgreSQLTestContainer.ownerJdbc()
                            .queryForObject(
                                    "SELECT count(*) FROM " + table + " WHERE workspace_id = ?", Long.class, ws))
                    .as(table)
                    .isZero();
        assertThat(run()).isEmpty();
    }

    private void unproven() {
        say("w1");
        sends.attempt(ws, item, "w1");
        sends.uncertain(ws, item, "w1");
    }

    /** The page of the plan looks up the send first, in the same transaction. */
    private Supplier<Long> settling(boolean sent) {
        return () -> Objects.requireNonNull(transactions.execute(_ -> {
            assertThat(sends.find(ws, "w1")).isPresent();
            return sends.settle(ws, item, "w1", author, sent);
        }));
    }

    private Boolean ending() {
        return Objects.requireNonNull(transactions.execute(_ -> {
            door.ended(new Receipt(
                    ws,
                    "w1",
                    StampIntegration.TOOL,
                    StampIntegration.STAMP,
                    ActionOutcome.CONFIRMED,
                    "stamp-9",
                    null,
                    List.of()));
            return true;
        }));
    }

    private Long erase() {
        return erase(author, "send_intent");
    }

    /** Erases the person from these stores in one transaction, in their order. */
    private Long erase(long account, String... stores) {
        var person = new PersonScope(account, List.of(), List.of());
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofJob(account);
            long gone = 0;
            for (String name : stores) {
                var store = store(name);
                gone += store.erase(store.select(person), person);
            }
            return gone;
        }));
    }

    /** The comments that an administrator has to look at when the author is erased. */
    private List<ExternalDelivery> placesOutside() {
        var person = new PersonScope(author, List.of(), List.of());
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofJob(author);
            var store = store("send_intent");
            return store.externalDeliveries(store.select(person));
        }));
    }

    private void ask() {
        transactions.executeWithoutResult(_ -> removals.ask(ws, item, "w1"));
    }

    private Removal removal() {
        return Objects.requireNonNull(removals.shown(ws, item).get(entry)).state();
    }

    private PersonDataContributor store(String name) {
        return catalog.contributors().stream()
                .filter(one -> one.store().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private Answer<Intent> say(String key) {
        return say(key, entry);
    }

    private Answer<Intent> say(String key, EntryKey... covers) {
        return door.say(
                ws,
                item,
                new Send(
                        key,
                        Sessions.shared(item),
                        Intent.Kind.TELL,
                        List.of(covers),
                        List.of(),
                        plans.picture(ws, item).n(),
                        TEXT,
                        List.of(),
                        // The words that tell each entry. Two entries cannot name the same ones.
                        Stream.of(covers)
                                .collect(Collectors.toMap(
                                        Function.identity(), one -> one.equals(entry) ? TEXT : "no error path")),
                        Set.of()),
                StampIntegration.STAMP.value(),
                Map.of("text", TEXT),
                "writer-1");
    }

    private Optional<ActionResult> run() {
        String lane = "act:" + connection + ":" + StampIntegration.WIDGET + ":widget-1";
        ActionTestSupport.due(jdbc, lane);
        return ActionTestSupport.runLane(context, executor, jdbc, lane);
    }

    private Intent intent(String key) {
        return sends.hold(ws, item, key).orElseThrow();
    }

    private Entry entry() {
        return plans.picture(ws, item).entries().stream()
                .filter(one -> one.key().equals(entry))
                .findFirst()
                .orElseThrow();
    }
}
