package de.tum.cit.aet.hephaestus.context.commands.declared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.context.commands.adapter.DeclaredActionPurge;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Target;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionReceipts.Receipt;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionSettings.Setting;
import de.tum.cit.aet.hephaestus.context.commands.declared.DeclaredActions.Offer;
import de.tum.cit.aet.hephaestus.context.commands.declared.DeclaredActions.Proposal;
import de.tum.cit.aet.hephaestus.context.commands.declared.DeclaredActions.Proposed;
import de.tum.cit.aet.hephaestus.context.commands.declared.StampIntegration.Gate;
import de.tum.cit.aet.hephaestus.context.commands.declared.StampIntegration.Receipts;
import de.tum.cit.aet.hephaestus.context.commands.declared.StampIntegration.StampTool;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.integrations.quillroom.QuillroomConnection;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.WorkDoor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLookupData;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * An integration declares two actions that no other code names ({@link StampIntegration}). They pass the offer, the
 * setting of the workspace, the outbox, the receipt and the lookup of a lost answer, and nothing but the declaration was
 * written for them.
 */
class DeclaredActionJourneyIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private DeclaredActions actions;

    @Autowired
    private ActionSettings settings;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private ApplicationContext context;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private TransactionTemplate transaction;

    @Autowired
    private StampTool tool;

    @Autowired
    private Receipts receipts;

    @Autowired
    private Gate gate;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private DeclaredActionPurge purge;

    @Autowired
    private WorkDoor sessions;

    @Autowired
    private ReviewLookupData work;

    @Autowired
    private WebTestClient http;

    private Workspace workspace;
    private ProviderUser admin;
    private long workspaceId;
    private long connectionId;
    private Target widget;

    @BeforeEach
    void setUp() {
        fixtureRows.update("DELETE FROM emergency_stop");
        SilentModeRows.turnOff(fixtureSql);
        tool.reset();
        StampIntegration.agree(sessions);
        receipts.ended.clear();
        receipts.losesNext = false;
        gate.stopped.clear();
        gate.asked.set(0);
        gate.undecided = false;
        admin = persistUser("stamper");
        workspace = createWorkspace("declared-actions", "Declared actions", "declared-actions", AccountType.ORG, admin);
        workspaceId = workspace.getId();
        connectionId = connect(workspaceId);
        widget = new Target(workspaceId, connectionId, StampIntegration.WIDGET, "widget-1");
    }

    /** The declaration names the kind that Work stores. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldAddressAStoredChangeOfEachTool(IdentityProviderType type) {
        var change = work.work(workspace, type, true);

        assertThat(actions.address(workspaceId, change.itemId()))
                .hasValueSatisfying(address -> assertThat(address.target().kind())
                        .isEqualTo(change.kind().value()));
    }

    @Test
    void shouldCarryAnActionThatOnlyItsIntegrationDeclaresFromTheOfferToTheReceipt() {
        assertThat(offered()).extracting(Offer::name).containsExactly(StampIntegration.STAMP);

        assertThat(stamp("first")).isEqualTo(new Proposed.Accepted("first", ActionOutcome.PENDING));
        assertThat(fixtureRows.queryForObject(
                        "SELECT kind FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?",
                        String.class,
                        workspaceId,
                        DeclaredActionAdapter.idempotencyKey(workspaceId, "first")))
                .isEqualTo("STAMP_WIDGET");
        assertThat(tool.writes).hasValue(0);

        assertThat(run()).containsInstanceOf(ActionResult.Done.class);

        assertThat(tool.stamps).containsValue("stamp-1").hasSize(1);
        var stored = actions.find(workspaceId, "first").orElseThrow();
        assertThat(stored.outcome()).isEqualTo(ActionOutcome.CONFIRMED);
        assertThat(stored.nativeId()).isEqualTo("stamp-1");
        assertThat(receipts.ended)
                .containsExactly(new Receipt(
                        workspaceId,
                        "first",
                        StampIntegration.TOOL,
                        StampIntegration.STAMP,
                        ActionOutcome.CONFIRMED,
                        "stamp-1",
                        null,
                        List.of()));
        // The same key is the same action: nothing is saved or sent a second time.
        assertThat(stamp("first")).isEqualTo(new Proposed.Accepted("first", ActionOutcome.CONFIRMED));
        assertThat(run()).isEmpty();
        assertThat(tool.writes).hasValue(1);
    }

    @Test
    void shouldFindItsStampByTheKeyInItWhenTheAnswerOfTheToolWasLost() {
        tool.losesAnswer = true;
        stamp("lost");

        assertThat(run()).containsInstanceOf(ActionResult.Reread.class);
        assertThat(actions.find(workspaceId, "lost").orElseThrow().outcome()).isEqualTo(ActionOutcome.PENDING);
        assertThat(receipts.ended).isEmpty();

        assertThat(run()).containsInstanceOf(ActionResult.Done.class);

        assertThat(tool.writes).as("the stamp is written once").hasValue(1);
        assertThat(actions.find(workspaceId, "lost").orElseThrow().outcome()).isEqualTo(ActionOutcome.CONFIRMED);
        assertThat(receipts.ended).extracting(Receipt::outcome).containsExactly(ActionOutcome.CONFIRMED);
    }

    @Test
    void shouldFollowTheSettingOfTheWorkspaceAndTheDefaultOfTheDeclaration() {
        assertThat(setting("STAMP_WIDGET"))
                .isEqualTo(new Setting(
                        "QUILLROOM",
                        "STAMP_WIDGET",
                        QuillroomConnection.KIND.displayName(),
                        null,
                        true,
                        true,
                        "Stamp",
                        "Puts a stamp with a text on the widget."));
        assertThat(setting("UNSTAMP_WIDGET").enabled()).isFalse();

        settings.choose(workspaceId, "QUILLROOM", "STAMP_WIDGET", false);

        assertThat(offered()).isEmpty();
        assertThat(stamp("off")).isEqualTo(new Proposed.Refused("The workspace switched the action off."));
        assertThat(actions.find(workspaceId, "off")).isEmpty();

        assertThat(settings.reset(workspaceId, "QUILLROOM", "STAMP_WIDGET")).isTrue();

        assertThat(offered()).extracting(Offer::name).containsExactly(StampIntegration.STAMP);
        assertThat(setting("STAMP_WIDGET").chosen()).isNull();
    }

    @Test
    void shouldReadTheSettingOnlyUnboundOrForTheBoundWorkspace() {
        long other = createWorkspace("stamp-bound", "Other", "stamp-bound", AccountType.ORG, persistUser("stamp-bound"))
                .getId();
        settings.choose(workspaceId, "QUILLROOM", "STAMP_WIDGET", false);

        assertThat(stampEnabled(null, workspaceId)).isFalse();
        assertThat(stampEnabled(workspaceId, workspaceId)).isFalse();
        assertThat(stampEnabled(other, workspaceId)).isFalse();
        // The other workspace chose nothing, so only the binding decides between the default and a refusal.
        assertThat(stampEnabled(null, other)).isTrue();
        assertThat(stampEnabled(other, other)).isTrue();
        assertThat(stampEnabled(workspaceId, other)).isFalse();
    }

    private boolean stampEnabled(@Nullable Long bound, long workspace) {
        ActionDeclaration stamp = StampIntegration.actions(tool).actions().stream()
                .filter(action -> action.name().equals(StampIntegration.STAMP))
                .findFirst()
                .orElseThrow();
        return Boolean.TRUE.equals(transaction.execute(_ -> {
            if (bound != null) owners.ofWorkspaceJob(bound);
            return settings.enabled(workspace, StampIntegration.TOOL, stamp);
        }));
    }

    @Test
    void shouldSendNothingWhenTheWorkspaceSwitchesTheActionOffBeforeItsTurn() {
        stamp("late");
        settings.choose(workspaceId, "QUILLROOM", "STAMP_WIDGET", false);

        assertThat(run()).containsInstanceOf(ActionResult.Cancelled.class);

        assertThat(tool.writes).hasValue(0);
        var stored = actions.find(workspaceId, "late").orElseThrow();
        assertThat(stored.outcome()).isEqualTo(ActionOutcome.NOT_ATTEMPTED);
        assertThat(stored.reason()).isEqualTo("The workspace switched the action off.");
        assertThat(receipts.ended).extracting(Receipt::outcome).containsExactly(ActionOutcome.NOT_ATTEMPTED);
    }

    @Test
    void shouldSendNothingWhenTheToolNoLongerAllowsTheActionAtItsTurn() {
        stamp("locked");
        tool.forbids = "The widget is locked.";

        assertThat(offered()).isEmpty();
        assertThat(run()).containsInstanceOf(ActionResult.Cancelled.class);

        assertThat(tool.writes).hasValue(0);
        assertThat(actions.find(workspaceId, "locked").orElseThrow().reason()).isEqualTo("The widget is locked.");
    }

    @Test
    void shouldReportTheRefusalOfTheToolAsFailed() {
        tool.refuses = "The widget is full.";
        stamp("full");

        assertThat(run()).containsInstanceOf(ActionResult.Failed.class);

        var stored = actions.find(workspaceId, "full").orElseThrow();
        assertThat(stored.outcome()).isEqualTo(ActionOutcome.FAILED);
        assertThat(stored.reason()).isEqualTo("The widget is full.");
    }

    @Test
    void shouldRemoveItsOwnStampThroughTheRemovalThatTheDeclarationNames() {
        stamp("mine");
        run();
        assertThat(offered()).as("off by default").extracting(Offer::name).containsExactly(StampIntegration.STAMP);
        settings.choose(workspaceId, "QUILLROOM", StampIntegration.UNSTAMP.value(), true);

        Offer removal = offered().stream()
                .filter(offer -> offer.name().equals(StampIntegration.UNSTAMP))
                .findFirst()
                .orElseThrow();
        assertThat(removal.own()).extracting(DeclaredActions.Own::key).containsExactly("mine");

        assertThat(propose(StampIntegration.UNSTAMP, Map.of("stamp", "mine"), "gone", widget))
                .isEqualTo(new Proposed.Accepted("gone", ActionOutcome.PENDING));
        assertThat(run()).containsInstanceOf(ActionResult.Done.class);

        assertThat(tool.stamps).isEmpty();
        assertThat(actions.find(workspaceId, "mine").orElseThrow().outcome()).isEqualTo(ActionOutcome.REMOVED);
        assertThat(offered()).extracting(Offer::name).containsExactly(StampIntegration.STAMP);
    }

    @Test
    void shouldTakeAStampBackForTheServerAlsoWhenTheWorkspaceSwitchedTheRemovalOff() {
        stamp("erase");
        run();

        assertThat(actions.takeBack(workspaceId, "erase", Instant.now()))
                .isEqualTo(new Proposed.Accepted("takeback:erase", ActionOutcome.PENDING));
        assertThat(run()).containsInstanceOf(ActionResult.Done.class);

        assertThat(tool.stamps).isEmpty();
        assertThat(actions.find(workspaceId, "erase").orElseThrow().outcome()).isEqualTo(ActionOutcome.REMOVED);
        assertThat(actions.takeBack(workspaceId, "erase", Instant.now())).isInstanceOf(Proposed.Refused.class);
    }

    @Test
    void shouldRefuseAnInputThatTheDeclarationDoesNotAllow() {
        assertThat(propose(StampIntegration.STAMP, Map.of(), "none", widget))
                .isEqualTo(new Proposed.Refused("The input text is missing."));
        assertThat(propose(StampIntegration.STAMP, Map.of("text", "a", "color", "red"), "more", widget))
                .isEqualTo(new Proposed.Refused("The action has no input color."));
        assertThat(propose(StampIntegration.STAMP, Map.of("text", "a"), "a key with spaces", widget))
                .isInstanceOf(Proposed.Refused.class);
        assertThat(propose(new ActionName("PAINT_WIDGET"), Map.of("text", "a"), "paint", widget))
                .isEqualTo(new Proposed.Refused("The tool declares no such action for a session."));
        stamp("one");
        assertThat(propose(
                        StampIntegration.STAMP,
                        Map.of("text", "a"),
                        "one",
                        new Target(workspaceId, connectionId, StampIntegration.WIDGET, "widget-2")))
                .isEqualTo(new Proposed.Refused("The key names another action."));
        assertThat(fixtureRows.queryForObject(
                        "SELECT count(*) FROM agent_action WHERE workspace_id = ?", Long.class, workspaceId))
                .isEqualTo(1L);
    }

    @Test
    void shouldSaveNoTextThatBreaksTheTextPolicyForAnyToolOrProposer() {
        String link = "See https://docs.example.org/export";

        assertThat(write("Ask @octocat", List.of(), "mention"))
                .isEqualTo(new Proposed.Refused("Rewrite the input text without the mention."));
        assertThat(write(link, List.of(), "link")).isInstanceOf(Proposed.Refused.class);
        assertThat(actions.find(workspaceId, "mention")).isEmpty();

        assertThat(write(link, List.of(link), "quoted"))
                .isEqualTo(new Proposed.Accepted("quoted", ActionOutcome.PENDING));
    }

    @Test
    void shouldNotLetOneWorkspaceAddressTheStampOfAnother() {
        stamp("theirs");
        run();
        Workspace other =
                createWorkspace("declared-other", "Other", "declared-other", AccountType.ORG, persistUser("other"));
        settings.choose(other.getId(), "QUILLROOM", StampIntegration.UNSTAMP.value(), true);
        Target otherWidget = new Target(other.getId(), connect(other.getId()), StampIntegration.WIDGET, "widget-1");

        assertThat(actions.find(other.getId(), "theirs")).isEmpty();
        assertThat(actions.offered(otherWidget, StampIntegration.TOOL, Account.APP))
                .extracting(Offer::name)
                .containsExactly(StampIntegration.STAMP);
        assertThat(propose(StampIntegration.UNSTAMP, Map.of("stamp", "theirs"), "steal", otherWidget))
                .isInstanceOf(Proposed.Refused.class);
        Target throughOurs = new Target(other.getId(), connectionId, StampIntegration.WIDGET, "widget-1");
        assertThat(propose(StampIntegration.STAMP, Map.of("text", "Seen"), "borrowed", throughOurs))
                .isEqualTo(new Proposed.Refused("The workspace has no such active connection."));
        assertThat(actions.find(other.getId(), "borrowed")).isEmpty();
        assertThat(tool.stamps).hasSize(1);
    }

    @Test
    void shouldSendTheActionsOfTwoWorkspacesThatUseTheSameKey() {
        Workspace other =
                createWorkspace("declared-other", "Other", "declared-other", AccountType.ORG, persistUser("other"));
        Target otherWidget = new Target(other.getId(), connect(other.getId()), StampIntegration.WIDGET, "widget-1");
        stamp("same");
        run();

        assertThat(propose(StampIntegration.STAMP, Map.of("text", "Seen"), "same", otherWidget))
                .isEqualTo(new Proposed.Accepted("same", ActionOutcome.PENDING));
        assertThat(run(lane(otherWidget.connectionId()))).containsInstanceOf(ActionResult.Done.class);

        assertThat(tool.writes).hasValue(2);
        assertThat(actions.find(workspaceId, "same").orElseThrow().outcome()).isEqualTo(ActionOutcome.CONFIRMED);
        assertThat(actions.find(other.getId(), "same").orElseThrow().outcome()).isEqualTo(ActionOutcome.CONFIRMED);
    }

    @Test
    void shouldAttemptNothingWhenTheOwnerOfTheSessionsStopsItBeforeItsTurn() {
        stamp("stopped");
        gate.stopped.add("stopped");

        run();

        assertThat(tool.writes).hasValue(0);
        assertThat(receipts.ended).extracting(Receipt::outcome).containsExactly(ActionOutcome.NOT_ATTEMPTED);
    }

    @Test
    void shouldSendLaterWithoutASpentAttemptWhenTheOwnerCannotDecideNow() {
        stamp("busy");
        gate.undecided = true;

        assertThat(run()).containsInstanceOf(ActionResult.NotWritten.class);

        assertThat(tool.writes).hasValue(0);
        assertThat(receipts.ended).isEmpty();
        assertThat(fixtureRows.queryForObject(
                        "SELECT attempts FROM agent_action WHERE workspace_id = ? AND idempotency_key = ?",
                        Integer.class,
                        workspaceId,
                        DeclaredActionAdapter.idempotencyKey(workspaceId, "busy")))
                .isZero();

        assertThat(run()).containsInstanceOf(ActionResult.Done.class);

        assertThat(tool.writes).hasValue(1);
        assertThat(receipts.ended).extracting(Receipt::outcome).containsExactly(ActionOutcome.CONFIRMED);
    }

    @Test
    void shouldAskTheOwnerAgainAndSendTheReceiptWhenTheServerDiesBeforeTheEndIsSaved() {
        stamp("stopped");
        gate.stopped.add("stopped");
        receipts.losesNext = true;

        run();

        assertThat(actions.find(workspaceId, "stopped").orElseThrow().outcome()).isEqualTo(ActionOutcome.PENDING);
        assertThat(receipts.ended).isEmpty();

        ActionTestSupport.expireLease(fixtureRows, lane());
        run();

        assertThat(gate.asked).hasValue(2);
        assertThat(tool.writes).hasValue(0);
        assertThat(receipts.ended).extracting(Receipt::outcome).containsExactly(ActionOutcome.NOT_ATTEMPTED);
    }

    @Test
    void shouldEndUncertainAndNeverNotAttemptedWhenTheOwnerStopsItAfterALostAnswer() {
        tool.losesAnswer = true;
        stamp("unsure");
        run();
        gate.stopped.add("unsure");
        tool.stamps.clear();

        run();

        assertThat(receipts.ended)
                .as("a write that may still land has no receipt yet")
                .isEmpty();

        while (run().isPresent()) {}

        assertThat(gate.asked).as("only the first start asks").hasValue(1);
        assertThat(tool.writes).hasValue(1);
        assertThat(receipts.ended).extracting(Receipt::outcome).containsExactly(ActionOutcome.UNCERTAIN);
    }

    @Test
    void shouldAttemptNothingWhenTheConnectionEndsBeforeItsTurn() {
        stamp("late");
        Connection connection = connections.findById(connectionId).orElseThrow();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(connection);

        run();

        assertThat(tool.writes).hasValue(0);
        assertThat(actions.find(workspaceId, "late").orElseThrow().outcome()).isEqualTo(ActionOutcome.NOT_ATTEMPTED);
        assertThat(receipts.ended).extracting(Receipt::outcome).containsExactly(ActionOutcome.NOT_ATTEMPTED);
    }

    @Test
    void shouldKeepAnActionReadableAndErasableWhenNoReleaseDeclaresItAnyMore() {
        fixtureRows.update("""
                INSERT INTO tool_action (workspace_id, action_key, tool, name, connection_id, item_kind, item, outcome,
                    native_id, created_at, ended_at)
                VALUES (?, 'old', 'QUILLROOM', 'RETIRED_ACTION', ?, 'fixture.widget', 'widget-1', 'CONFIRMED', 'n-1', now(),
                    now())
                """, workspaceId, connectionId);
        transaction.executeWithoutResult(_ -> {
            owners.ofWorkspaceJob(workspaceId);
            fixtureRows.update("""
                    INSERT INTO workspace_action_setting (workspace_id, tool, action, enabled, changed_at)
                    VALUES (?, 'QUILLROOM', 'RETIRED_ACTION', true, now())
                    """, workspaceId);
        });

        assertThat(actions.find(workspaceId, "old").orElseThrow().name()).isEqualTo("RETIRED_ACTION");
        assertThat(actions.on(widget))
                .extracting(DeclaredActions.ProposedAction::key)
                .containsExactly("old");
        assertThat(setting("RETIRED_ACTION"))
                .isEqualTo(new Setting("QUILLROOM", "RETIRED_ACTION", null, true, null, false, null, null));
        assertThat(offered()).extracting(Offer::name).containsExactly(StampIntegration.STAMP);
        assertThatThrownBy(() -> settings.choose(workspaceId, "QUILLROOM", "RETIRED_ACTION", true))
                .isInstanceOf(EntityNotFoundException.class);
        assertThat(actions.takeBack(workspaceId, "old", Instant.now()))
                .isEqualTo(new Proposed.Refused("This release declares no removal for the action."));

        assertThat(settings.reset(workspaceId, "QUILLROOM", "RETIRED_ACTION")).isTrue();
        Integer forgotten = transaction.execute(_ -> actions.forget(workspaceId, List.of("old")));
        assertThat(forgotten).isEqualTo(1);

        assertThat(actions.find(workspaceId, "old")).isEmpty();
        assertThat(settings.list(workspaceId)).extracting(Setting::action).doesNotContain("RETIRED_ACTION");
    }

    @Test
    void shouldRefuseANewProposalUnderTheKeyOfAForgottenAction() {
        stamp("gone");
        run();
        transaction.executeWithoutResult(_ -> actions.forget(workspaceId, List.of("gone")));

        assertThat(stamp("gone"))
                .isEqualTo(new Proposed.Refused(
                        "The key names an action that was forgotten. A new action needs a new key."));

        assertThat(run()).isEmpty();
        assertThat(actions.find(workspaceId, "gone")).isEmpty();
        assertThat(tool.writes).hasValue(1);
    }

    @Test
    void shouldLetAnAdminSwitchAnActionAndResetItWithARecordOfBoth() {
        settings(HttpMethod.PUT, "/QUILLROOM/STAMP_WIDGET", admin, "{\"enabled\":false}")
                .expectStatus()
                .isOk();
        assertThat(setting("STAMP_WIDGET").chosen()).isFalse();
        settings(HttpMethod.DELETE, "/QUILLROOM/STAMP_WIDGET", admin, null)
                .expectStatus()
                .isOk();
        AuditedRequestCheck.assertNoViolations();
        settings(HttpMethod.DELETE, "/QUILLROOM/STAMP_WIDGET", admin, null)
                .expectStatus()
                .isOk();
        AuditedRequestCheck.acceptUnchanged(ActionSettingsController.class, "reset");

        assertThat(setting("STAMP_WIDGET").chosen()).isNull();
        assertThat(fixtureRows.queryForList("""
                        SELECT new_value::jsonb ->> 'enabled' FROM config_audit_event
                         WHERE workspace_id = ? AND new_value::jsonb ->> 'action' = 'STAMP_WIDGET' ORDER BY id
                        """, String.class, workspaceId)).containsExactly("false", "true");
    }

    @Test
    void shouldRefuseAChoiceWithoutAValueOrForAnUnknownAction() {
        settings(HttpMethod.PUT, "/QUILLROOM/STAMP_WIDGET", admin, "{}")
                .expectStatus()
                .isBadRequest();
        settings(HttpMethod.PUT, "/QUILLROOM/not-a-name", admin, "{\"enabled\":true}")
                .expectStatus()
                .isNotFound();
        settings(HttpMethod.PUT, "/NO_TOOL/STAMP_WIDGET", admin, "{\"enabled\":true}")
                .expectStatus()
                .isNotFound();
        assertThat(setting("STAMP_WIDGET").chosen()).isNull();
    }

    @Test
    void shouldKeepTheSettingsFromMembersAndFromAdminsOfAnotherWorkspace() {
        var member = persistUser("stamp-member");
        ensureMembership(workspace, member, WorkspaceRole.MEMBER);
        var outsider = persistUser("stamp-outsider");
        createWorkspace("stamp-outside", "Other", "stamp-outside", AccountType.ORG, outsider);

        for (var method : List.of(HttpMethod.PUT, HttpMethod.DELETE)) {
            String body = method.equals(HttpMethod.PUT) ? "{\"enabled\":false}" : null;
            settings(method, "/QUILLROOM/STAMP_WIDGET", member, body)
                    .expectStatus()
                    .isForbidden();
            settings(method, "/QUILLROOM/STAMP_WIDGET", outsider, body)
                    .expectStatus()
                    .isNotFound();
        }
        settings(HttpMethod.GET, "", member, null).expectStatus().isForbidden();
        settings(HttpMethod.GET, "", outsider, null).expectStatus().isNotFound();
        assertThat(setting("STAMP_WIDGET").chosen()).isNull();
    }

    @Test
    void shouldNeverSendARetryFromBeforeAStopThatIsFirstDueAfterIt() {
        Instant cause = Instant.now();
        stamp("before", cause);
        gate.undecided = true;
        assertThat(run()).as("the send waits for its retry").containsInstanceOf(ActionResult.NotWritten.class);

        stopReleaseAndAllowSends();
        var restarted = ActionTestSupport.restarted(context);
        ActionTestSupport.due(fixtureRows, lane());

        assertThat(ActionTestSupport.runLane(context, restarted, fixtureRows, lane()))
                .contains(new ActionResult.Cancelled(ActionStopReason.SILENCED));

        String reason = "Silent mode held the action back.";
        var stored = actions.find(workspaceId, "before").orElseThrow();
        assertThat(stored.outcome()).isEqualTo(ActionOutcome.NOT_ATTEMPTED);
        assertThat(stored.reason()).isEqualTo(reason);
        assertThat(receipts.ended)
                .singleElement()
                .returns(ActionOutcome.NOT_ATTEMPTED, Receipt::outcome)
                .returns(reason, Receipt::reason);
        assertThat(run()).as("the end is final").isEmpty();
        // The session can say the same again under a new key, and the cause is still the old one.
        assertThat(stamp("again", cause)).isEqualTo(new Proposed.Refused(DeclaredActions.HELD_BACK));
        assertThat(actions.find(workspaceId, "again")).isEmpty();
        assertThat(tool.writes).hasValue(0);

        stamp("new");
        assertThat(run()).containsInstanceOf(ActionResult.Done.class);
        assertThat(tool.writes).as("new work is sent once").hasValue(1);
    }

    @Test
    void shouldRefuseANewActionWhileSilentModeIsOn() {
        SilentModeRows.turnOn(fixtureSql);

        assertThat(stamp("silent")).isEqualTo(new Proposed.Refused(DeclaredActions.HELD_BACK));

        assertThat(actions.find(workspaceId, "silent")).isEmpty();
    }

    @Test
    void shouldTakeAStampBackAfterAStopThatCameBeforeItsTurn() {
        stamp("erase");
        run();
        actions.takeBack(workspaceId, "erase", Instant.now());

        stopReleaseAndAllowSends();

        assertThat(run()).containsInstanceOf(ActionResult.Done.class);
        assertThat(tool.stamps).isEmpty();
        assertThat(actions.find(workspaceId, "erase").orElseThrow().outcome()).isEqualTo(ActionOutcome.REMOVED);
    }

    @Test
    void shouldFindAStampFromBeforeAStopAndNotWriteItAgain() {
        tool.losesAnswer = true;
        stamp("lost");
        assertThat(run()).containsInstanceOf(ActionResult.Reread.class);

        stopReleaseAndAllowSends();

        assertThat(run()).containsInstanceOf(ActionResult.Done.class);
        assertThat(tool.writes).hasValue(1);
        assertThat(receipts.ended).extracting(Receipt::outcome).containsExactly(ActionOutcome.CONFIRMED);
    }

    /**
     * An instance admin stops the instance and releases the stop. An organization admin then turns off silent mode, which
     * the stop turned on.
     */
    private void stopReleaseAndAllowSends() {
        String token = "mock-jwt-admin-" + persistInstanceAdmin("Stop admin").getId();
        change(HttpMethod.PUT, "/admin/settings/emergency-stop", token, null, null);
        change(HttpMethod.DELETE, "/admin/settings/emergency-stop", token, "emergency_stop", null);
        String organizationAdmin = "mock-jwt-organization-admin-"
                + persistOrganizationAdmin("Silent mode admin").getId();
        change(
                HttpMethod.PATCH,
                "/admin/settings/silent-mode",
                organizationAdmin,
                "silent_mode",
                "{\"engaged\":false}");
    }

    /** @param tagOf the table whose revision the change names */
    private void change(HttpMethod method, String path, String token, @Nullable String tagOf, @Nullable String body) {
        var request = http.method(method).uri(path).headers(headers -> {
            headers.setBearerAuth(token);
            if (tagOf != null)
                headers.setIfMatch(
                        "\"" + fixtureRows.queryForObject("SELECT revision FROM " + tagOf, String.class) + "\"");
        });
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).bodyValue(body);
        request.exchange().expectStatus().isOk().expectBody(Void.class);
    }

    private WebTestClient.ResponseSpec settings(
            HttpMethod method, String path, ProviderUser user, @Nullable String body) {
        var request = http.method(method)
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/action-settings" + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + accountId(user)));
        if (body != null) request.contentType(MediaType.APPLICATION_JSON).bodyValue(body);
        return request.exchange();
    }

    @Test
    void shouldDeleteTheActionsAndTheSettingsOfAPurgedWorkspaceOnly() {
        stamp("purged");
        settings.choose(workspaceId, "QUILLROOM", "STAMP_WIDGET", false);
        var other = createWorkspace("stamp-stays", "Other", "stamp-stays", AccountType.ORG, persistUser("stamp-stays"));
        settings.choose(other.getId(), "QUILLROOM", "STAMP_WIDGET", false);

        transaction.executeWithoutResult(_ -> {
            purge.deleteWorkspaceData(workspaceId);
            purge.deleteBoundRows(workspaceId);
        });

        assertThat(actions.find(workspaceId, "purged")).isEmpty();
        assertThat(setting("STAMP_WIDGET").chosen()).isNull();
        assertThat(settings.list(other.getId()))
                .filteredOn(setting -> setting.action().equals("STAMP_WIDGET"))
                .extracting(Setting::chosen)
                .containsExactly(false);
    }

    @Test
    void shouldSendNothingWhenTheWorkspaceIsPurgedAfterAWorkerTookTheAction() {
        stamp("stale");
        tool.whenAsked = () -> transaction.executeWithoutResult(_ -> purge.deleteWorkspaceData(workspaceId));

        run();

        assertThat(tool.writes).hasValue(0);
        assertThat(receipts.ended).isEmpty();
    }

    private List<Offer> offered() {
        return actions.offered(widget, StampIntegration.TOOL, Account.APP);
    }

    private Proposed stamp(String key) {
        return stamp(key, Instant.now());
    }

    private Proposed stamp(String key, Instant cause) {
        return actions.propose(new Proposal(
                widget,
                StampIntegration.TOOL,
                StampIntegration.STAMP,
                Account.APP,
                null,
                Map.of("text", "Seen"),
                List.of(),
                text -> "record of " + text,
                key,
                cause));
    }

    private Proposed write(String text, List<String> quotes, String key) {
        return actions.propose(new Proposal(
                widget,
                StampIntegration.TOOL,
                StampIntegration.STAMP,
                Account.APP,
                null,
                Map.of("text", text),
                quotes,
                words -> "record of " + words,
                key,
                Instant.now()));
    }

    private Proposed propose(ActionName name, Map<String, String> inputs, String key, Target target) {
        return actions.propose(new Proposal(
                target,
                StampIntegration.TOOL,
                name,
                Account.APP,
                null,
                inputs,
                List.of(),
                text -> "record of " + text,
                key,
                Instant.now()));
    }

    private Setting setting(String action) {
        return settings.list(workspaceId).stream()
                .filter(setting -> setting.action().equals(action))
                .findFirst()
                .orElseThrow();
    }

    /** Runs the head of the widget's lane as the executor does, also one that waits to read back. */
    private Optional<ActionResult> run() {
        return run(lane());
    }

    private Optional<ActionResult> run(String lane) {
        ActionTestSupport.due(fixtureRows, lane);
        return ActionTestSupport.runLane(context, executor, fixtureRows, lane);
    }

    private String lane() {
        return lane(connectionId);
    }

    private static String lane(long connection) {
        return "act:" + connection + ":fixture.widget:widget-1";
    }

    private long connect(long workspace) {
        return Objects.requireNonNull(
                connections.saveAndFlush(StampIntegration.connection(workspace)).getId());
    }
}
