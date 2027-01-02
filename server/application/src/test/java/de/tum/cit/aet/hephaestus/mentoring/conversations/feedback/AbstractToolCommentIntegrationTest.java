package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.commands.spi.IntegrationActions;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Entry;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans.Told;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends.Send;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.People;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.PlanUpdates;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * A comment of Hephaestus on a change tells its author. The plan, the outbox of the integrations and the database role
 * are real. Only the answers of the tool are fixed.
 */
abstract class AbstractToolCommentIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String TEXT = "The upload has no error path.";

    /** The id of the comment in the tool. */
    static final String COMMENT = "77";

    @Autowired
    ItemPlans plans;

    @Autowired
    ItemSends sends;

    @Autowired
    TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    JdbcTemplate jdbc;

    @Autowired
    private IntegrationActions actions;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    ApplicationContext context;

    @Autowired
    private ObjectMapper mapper;

    long ws;
    long author;
    long item;

    /**
     * The send {@code w1} tells the author of a new change one thing, and the tool confirms the comment.
     *
     * @return what the comment tells
     */
    EntryKey commentOn(ItemKind kind) {
        var person = persistUser("comment-author");
        author = accountId(person);
        var workspace = createWorkspace("tool-comment", "Tool comment", "tool-comment-org", AccountType.ORG, person);
        ws = workspace.getId();
        long connection = WorkFixtures.active(ws, kind);
        item = WorkFixtures.supply(ws, connection, kind, "7001", null).itemId();
        var entry = found("review-1", "A");
        decide("w1", entry);

        String tool = Objects.requireNonNull(kind.sourceTool()).toLowerCase(Locale.ROOT);
        var now = Instant.now();
        String target = Long.toString(item);
        var source = new IntegrationActions.Source(
                new Principal(ws, connection, 1, tool, "team", "hephaestus"),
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
        var confirms = mock(ActionAdapter.class);
        when(confirms.execute(any())).thenAnswer(call -> {
            var receipt = mapper.createObjectNode();
            receipt.set("source", call.<ActionAttempt>getArgument(0).payload().required("source"));
            var part = receipt.putArray("parts").addObject();
            part.putObject("location").put("object", COMMENT).put("place", "conversation");
            part.putArray("findings");
            return new ActionResult.Done(receipt.toString(), COMMENT);
        });
        assertThat(attempt(confirms)).isTrue();
        assertThat(sends.hold(ws, item, "w1").orElseThrow().receipt()).isEqualTo(COMMENT);
        return entry;
    }

    /** A review finds one thing that the work can tell its author. */
    EntryKey found(String review, String version) {
        var found = new EntryKey(UUID.randomUUID(), People.person(author), Place.WORK);
        plans.reviewCompleted(
                ws,
                item,
                UUID.randomUUID(),
                review,
                version,
                List.of(PlanUpdates.said(found.problem(), Told.onWork(found.person()))));
        return found;
    }

    /** The shared session decides to tell this. */
    void decide(String key, EntryKey told) {
        var send = new Send(
                key,
                Sessions.shared(item),
                Intent.Kind.TELL,
                List.of(told),
                List.of(),
                plans.picture(ws, item).n(),
                TEXT,
                List.of(),
                Map.of(told, TEXT),
                Set.of());
        assertThat(sends.send(ws, item, send)).isInstanceOf(Answer.Done.class);
    }

    /** @return whether a removal waited for the tool */
    boolean toolRemoves(ActionResult answer) {
        var tool = mock(ActionAdapter.class);
        when(tool.execute(any())).thenReturn(answer);
        return attempt(tool);
    }

    /** @return whether an action waits that the executor may not take */
    boolean holdsTheTool() {
        return waiting().stream()
                .anyMatch(id -> ActionTestSupport.claim(context, executor, id).isEmpty());
    }

    private List<UUID> waiting() {
        return jdbc
                .queryForList(
                        "SELECT id FROM agent_action WHERE workspace_id=? AND kind='INTEGRATION' AND state='ADMITTED'",
                        UUID.class,
                        ws)
                .stream()
                .map(Objects::requireNonNull)
                .toList();
    }

    private boolean attempt(ActionAdapter tool) {
        var waiting = waiting();
        if (waiting.isEmpty()) return false;
        assertThat(waiting).hasSize(1);
        assertThat(ActionTestSupport.claim(context, executor, waiting.getFirst())
                        .orElseThrow()
                        .apply(tool))
                .isNotNull();
        return true;
    }

    Entry entry(EntryKey key) {
        return plans.picture(ws, item).entries().stream()
                .filter(one -> one.key().equals(key))
                .findFirst()
                .orElseThrow();
    }
}
