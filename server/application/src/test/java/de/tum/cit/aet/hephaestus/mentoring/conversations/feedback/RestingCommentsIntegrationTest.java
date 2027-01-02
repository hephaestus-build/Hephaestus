package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.commands.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineDocumentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.outline.entities.items.domain.OutlineTestFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.CommentRemovals;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Entry;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Told;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.News;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.People;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PlanUpdates;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentoring.privacy.adapter.FeedbackPlanPersonDataCatalog;
import de.tum.cit.aet.hephaestus.mentoring.privacy.conversations.feedback.ErasureRemovals;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ExternalDelivery;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelection;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataSelectionIncomplete;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStillRemoving;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.IdempotentListenerIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * A comment on a pull request tells its author, and it can rest on the work of a colleague. The plan, the outbox of the
 * integrations and the database role are real. Only the answers of the tool are fixed.
 */
class RestingCommentsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String TEXT = "The upload has no error path.";
    private static final ItemKind CHANGE = new ItemKind(ItemKind.GITHUB_PULL_REQUEST);
    /** The id of the comment in the tool. */
    private static final String COMMENT = "77";

    @Autowired
    private ItemPlans plans;

    @Autowired
    private ItemSends sends;

    @Autowired
    private IntegrationActions actions;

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
    private FeedbackPlanPersonDataCatalog catalog;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private OutlineDocumentRepository outlineDocuments;

    @Autowired
    private ObjectMapper mapper;

    private Workspace workspace;
    private long ws;
    private long author;
    private long item;
    private long connection;
    private EntryKey entry;

    @BeforeEach
    void commentOnAPullRequest() {
        var person = persistUser("resting-author");
        author = accountId(person);
        workspace = createWorkspace("resting", "Resting", "resting-org", AccountType.ORG, person);
        ws = workspace.getId();
        connection = WorkFixtures.active(ws, CHANGE);
        item = WorkFixtures.supply(ws, connection, CHANGE, "7001", null).itemId();
        entry = new EntryKey(UUID.randomUUID(), People.person(author), Place.WORK);
        plans.reviewCompleted(
                ws,
                item,
                UUID.randomUUID(),
                "review-1",
                "A",
                List.of(PlanUpdates.said(entry.problem(), Told.onWork(entry.person()))));
        tell();
    }

    /** The comment tells the author, and it can show what a colleague wrote. Nothing on the work says whose erasure it is. */
    @Test
    void shouldTakeBackACommentThatRestsOnAnErasedColleagueAndKeepWhatTheAuthorWasTold() {
        var colleague = restsOnAColleague("resting-colleague");
        long before = plans.picture(ws, item).n();

        prepareErasure(colleague);
        prepareErasure(colleague);
        assertThatThrownBy(() -> eraseResting(colleague))
                .as("the tool still shows the comment")
                .isInstanceOf(PersonDataStillRemoving.class);
        assertThat(toolRemoves(new ActionResult.Done(null))).isTrue();
        prepareErasure(colleague);
        assertThat(toolRemoves(new ActionResult.Done(null)))
                .as("each pass asks for the same removal")
                .isFalse();

        assertThat(entry()).extracting(Entry::state, Entry::tookBack).containsExactly(Entry.State.SAID, true);
        assertThat(plans.since(ws, item, Sessions.shared(item), before))
                .extracting(News::what)
                .as("the session hears that the removal starts and that it ended, and no person is named")
                .containsExactly("Hephaestus removes one of its comments", "removed: the comment that must go");
        assertThat(restingPlaces(colleague)).isEmpty();
        assertThat(eraseResting(colleague)).isEqualTo(1);
        assertThat(restingRows(colleague).rows()).isEmpty();
        assertThat(sends.hold(ws, item, "w1").orElseThrow().state()).isEqualTo(Intent.State.CONFIRMED);
        assertThat(placesAboutTheAuthor())
                .as("a later erasure of the author lists no comment that is gone")
                .isEmpty();

        var next = new EntryKey(UUID.randomUUID(), entry.person(), Place.WORK);
        plans.reviewCompleted(
                ws,
                item,
                UUID.randomUUID(),
                "review-2",
                "A",
                List.of(PlanUpdates.said(next.problem(), Told.onWork(next.person()))));
        var later = new Send(
                "w2",
                Sessions.shared(item),
                Intent.Kind.TELL,
                List.of(next),
                List.of(),
                plans.picture(ws, item).n(),
                TEXT,
                List.of(),
                Map.of(next, TEXT),
                Set.of());
        assertThat(sends.send(ws, item, later)).isInstanceOf(Answer.Done.class);
        assertThat(sends.attempt(ws, item, "w2").go())
                .as("the erasure of a colleague does not silence the author's work")
                .isTrue();
    }

    /** The erasure deletes the message in a later step, so the comment must name the person before that. */
    @Test
    void shouldTakeBackACommentOnlyWhenItsSenderHadReadWorkOfThePerson() {
        var user = persistUser("resting-read");
        ensureMembership(workspace, user, Membership.WorkspaceRole.MEMBER);
        long account = accountId(user);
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

        senderHadLookedAt(others);
        prepareErasure(colleague);
        assertThat(restingRows(colleague).rows()).isEmpty();
        assertThat(toolRemoves(new ActionResult.Done(null))).isFalse();

        senderHadLookedAt(theirs);
        prepareErasure(colleague);
        jdbc.update("DELETE FROM slack.message WHERE author_account_id=?", account);
        assertThat(toolRemoves(new ActionResult.Done(null))).isTrue();
        assertThat(eraseResting(colleague)).isEqualTo(1);
    }

    /** The preparation has no transaction of its own, and the rows of a document open only inside their workspace. */
    @Test
    void shouldTakeBackACommentWhoseSenderHadReadADocumentOfThePerson() {
        var document =
                OutlineTestFixtures.document(outlineDocuments, OutlineTestFixtures.connection(connections, workspace));
        var colleague = new PersonScope(
                accountId(persistUser("resting-document")),
                List.of(),
                List.of(),
                List.of(),
                List.of(Objects.requireNonNull(document.getId())),
                List.of());
        senderHadLookedAt(Objects.requireNonNull(document.getItemId()));

        prepareErasure(colleague);

        assertThat(toolRemoves(new ActionResult.Done(null))).isTrue();
        assertThat(eraseResting(colleague)).isEqualTo(1);
    }

    /** The tool refuses. An administrator gets the place, and no words and no reason. */
    @Test
    void shouldGiveThePlaceOfARestingCommentThatCouldNotBeTakenBack() {
        var colleague = restsOnAColleague("resting-stuck");

        prepareErasure(colleague);
        assertThat(toolRemoves(new ActionResult.Failed(ActionStopReason.REJECTED)))
                .isTrue();

        assertThat(restingPlaces(colleague))
                .as("the kind of the work names the tool")
                .containsExactly(new ExternalDelivery(ws, ItemKind.GITHUB_PULL_REQUEST + " " + COMMENT));
        assertThat(eraseResting(colleague))
                .as("the administrator has seen this selection")
                .isEqualTo(1);
    }

    /** A pass that began before the removal failed did not show the place to anybody. */
    @Test
    void shouldStopWhenTheRemovalFailedAfterTheSelection() {
        var colleague = restsOnAColleague("resting-late");
        var before = restingRows(colleague);
        prepareErasure(colleague);
        assertThat(toolRemoves(new ActionResult.Failed(ActionStopReason.REJECTED)))
                .isTrue();

        assertThatThrownBy(() -> resting(colleague, (store, _) -> store.erase(before, colleague)))
                .isInstanceOf(PersonDataSelectionIncomplete.class);
    }

    /** The tool can no longer find either receipt. A retry must leave one final decision per comment. */
    @Nested
    class MissingReceipts implements IdempotentListenerIntegrationTest<ErasureRemovals, RestingComment> {
        @Autowired
        private CommentRemovals removals;

        @Autowired
        private Clock clock;

        private int next = 7100;

        @Override
        public Events<RestingComment> newEvents() {
            long work = WorkFixtures.supply(ws, connection, CHANGE, Integer.toString(++next), null)
                    .itemId();
            return new Events<>(
                    new RestingComment(UUID.randomUUID(), ws, work, "81"),
                    new RestingComment(UUID.randomUUID(), ws, work, "82"));
        }

        @Override
        public void deliver(RestingComment event) {
            var listener = new ErasureRemovals(removals, actions, sends, clock);
            transactions.executeWithoutResult(_ -> listener.remove(event));
        }

        @Override
        public Object stateAfter(Events<RestingComment> events) {
            for (var event : List.of(events.first(), events.second())) {
                var decision =
                        sends.hold(ws, event.itemId(), "erasure:" + event.id()).orElseThrow();
                assertThat(decision.state()).isEqualTo(Intent.State.NOT_ATTEMPTED);
                assertThat(decision.dependsOn()).containsExactly("comment:" + event.receipt());
            }
            return plans.picture(ws, events.first().itemId()).n();
        }
    }

    /** The shared session tells the author, and the tool confirms the comment. */
    private void tell() {
        var send = new Send(
                "w1",
                Sessions.shared(item),
                Intent.Kind.TELL,
                List.of(entry),
                List.of(),
                plans.picture(ws, item).n(),
                TEXT,
                List.of(),
                Map.of(entry, TEXT),
                Set.of());
        assertThat(sends.send(ws, item, send)).isInstanceOf(Answer.Done.class);
        var now = Instant.now();
        String target = Long.toString(item);
        var source = new IntegrationActions.Source(
                new Principal(ws, connection, 1, "github", "team", "hephaestus[bot]"),
                new Cause(new Receiver(ws, connection), Optional.empty(), "review-1", now),
                "session",
                "w1",
                target,
                Optional.empty(),
                new Integration.State(new ProviderVersion("head"), "readers", "latest", "open"),
                "comment",
                "w1",
                false,
                List.of(Set.of()));
        transactions.executeWithoutResult(_ -> actions.enqueue(
                source,
                new ActionInput.Comment(new ActionInput.Address(target, Optional.empty()), Optional.empty(), TEXT),
                null,
                null,
                now.plus(Duration.ofHours(1))));
        var tool = mock(ActionAdapter.class);
        when(tool.execute(any())).thenAnswer(call -> {
            var receipt = mapper.createObjectNode();
            receipt.set("source", call.<ActionAttempt>getArgument(0).payload().required("source"));
            var part = receipt.putArray("parts").addObject();
            part.putObject("location").put("object", COMMENT).put("place", "conversation");
            part.putArray("findings");
            return new ActionResult.Done(receipt.toString(), COMMENT);
        });
        assertThat(attempt(tool)).isTrue();
        assertThat(sends.hold(ws, item, "w1").orElseThrow().receipt()).isEqualTo(COMMENT);
    }

    /** @return whether a removal waited for the tool */
    private boolean toolRemoves(ActionResult answer) {
        var tool = mock(ActionAdapter.class);
        when(tool.execute(any())).thenReturn(answer);
        return attempt(tool);
    }

    private boolean attempt(ActionAdapter tool) {
        var waiting = jdbc.queryForList(
                "SELECT id FROM agent_action WHERE workspace_id=? AND kind='INTEGRATION' AND state='ADMITTED'",
                UUID.class,
                ws);
        if (waiting.isEmpty()) return false;
        assertThat(waiting).hasSize(1);
        var _ = ActionTestSupport.claim(context, executor, waiting.getFirst())
                .orElseThrow()
                .apply(tool);
        return true;
    }

    /** As the evidence of its Finding says, the comment can show words of the returned person. */
    private PersonScope restsOnAColleague(String login) {
        long colleague = accountId(persistUser(login));
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE send_intent SET writer_account_ids=ARRAY[?]::bigint[] WHERE item_id=? AND intent_key='w1'",
                        colleague,
                        item);
        return new PersonScope(colleague, List.of(), List.of());
    }

    private void senderHadLookedAt(long read) {
        PostgreSQLTestContainer.ownerJdbc()
                .update(
                        "UPDATE send_intent SET looked=ARRAY[?] WHERE item_id=? AND intent_key='w1'",
                        Looked.item(read),
                        item);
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
        return in("resting_comment", person, read);
    }

    private List<ExternalDelivery> placesAboutTheAuthor() {
        return in(
                "send_intent",
                new PersonScope(author, List.of(), List.of()),
                (store, selected) -> store.externalDeliveries(selected));
    }

    private <T> T in(String name, PersonScope person, BiFunction<PersonDataContributor, PersonDataSelection, T> read) {
        return Objects.requireNonNull(transactions.execute(_ -> {
            owners.ofJob(Objects.requireNonNull(person.accountId()));
            var store = store(name);
            return read.apply(store, store.select(person));
        }));
    }

    private PersonDataContributor store(String name) {
        return catalog.contributors().stream()
                .filter(one -> one.store().equals(name))
                .findFirst()
                .orElseThrow();
    }

    private Entry entry() {
        return plans.picture(ws, item).entries().stream()
                .filter(one -> one.key().equals(entry))
                .findFirst()
                .orElseThrow();
    }
}
