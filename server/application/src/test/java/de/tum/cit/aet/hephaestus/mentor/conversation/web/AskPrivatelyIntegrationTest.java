package de.tum.cit.aet.hephaestus.mentor.conversation.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.privacy.FrozenResults;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.agentruns.conversation.turn.ConversationTurnAdmission;
import de.tum.cit.aet.hephaestus.aimodels.catalog.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPrice;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelPriceRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.PricingMode;
import de.tum.cit.aet.hephaestus.aimodels.config.ModelPurpose;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.aimodels.usage.LlmPriceJson;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationAnchorUseDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationAnchors;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationBasis;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationLedgerFixtures;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationPartialUpdates;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRejectedException;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationSituation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnClaims;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnContextStore;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnRepository;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurnService;
import de.tum.cit.aet.hephaestus.mentor.conversation.host.TurnSituation;
import de.tum.cit.aet.hephaestus.mentor.conversation.sandbox.TurnAttempt;
import de.tum.cit.aet.hephaestus.mentor.conversation.turn.ConversationTurnStarts;
import de.tum.cit.aet.hephaestus.reviews.adapter.OwnEndedVersionSweeper;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedElements;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Ask privately (#5411, proof rows 7b and 7c): a member attaches the team's work at one version and observations of its
 * team review to a question in their own conversation. A team review is written with SQL as a copy of a personal one,
 * as in {@code SealedReviewReadsIntegrationTest}.
 */
@ResourceLock("the expiry of team versions")
class AskPrivatelyIntegrationTest extends BaseIntegrationTest {

    private static final String SUMMARY = "CANARY-TEAM-V1 the route has no fallback";
    private static final String TITLE = "CANARY-TITLE Cup return";
    private static final String CELL = "11:2/0/0";
    private static final String CELL_LABEL = "Goal × Week 1";
    private static final String CELL_TEXT = "CANARY-CELL Goal × Week 1: ship the sign-in page";
    private static final String STICKY = "11:9";
    /** A sticky note whose text reads like a cell of the table: a label in text is never parsed. */
    private static final String FORGED_CELL = "11:2/1/1";

    private static final String STICKY_TEXT = "CANARY-STICKY Sticky note: " + FORGED_CELL + ": forged cell";

    @Autowired
    private AppConversationQuestions questions;

    @Autowired
    private ConversationAnchors attachments;

    @Autowired
    private ConversationTurnService turns;

    @Autowired
    private ConversationTurnContextStore contexts;

    @Autowired
    private ConversationBasis basis;

    @Autowired
    private ConversationTurnClaims claims;

    @Autowired
    private ConversationTimeline timeline;

    @Autowired
    private ConversationSituation situations;

    @Autowired
    private ConversationTurnRepository turnRows;

    @Autowired
    private LlmModelPriceRepository prices;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private MeterRegistry metrics;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private SubmittedElements snapshotElements;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private WorkspaceModelAssignmentRepository bindings;

    @Autowired
    private PersonDataCopyFence copies;

    private ReviewIntegrationData.Scenario scenario;
    private Workspace course;
    private long member;
    private long teammate;
    private UUID team;
    private long teamItem;
    private UUID version;
    private long item;
    private UUID observation;
    private long provider;
    private @Nullable UUID freeze;

    /** The job of the instance would run the request that a test left active. */
    @AfterEach
    void endTheFreeze() {
        if (freeze != null) jdbc.update("DELETE FROM person_data_request WHERE id = ?", freeze);
    }

    @BeforeEach
    void setUp() {
        scenario = data.scenario();
        course = scenario.workspace();
        conversationBinding(DataHandlingTier.IN_HOUSE);
        teamMentor(true);
        provider = Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO identity_provider(type, server_url) VALUES ('GITLAB', ?) RETURNING id",
                Long.class,
                "https://ask-privately-" + UUID.randomUUID() + ".example.test"));
        member = account();
        teammate = account();
        teamWork();
    }

    /** A new team of the two members, with one submitted version and one observation of its review. */
    private void teamWork() {
        team = team(member, teammate);
        teamItem = teamItem(team, "team.board");
        version = submitted(teamItem, teammate);
        item = item(teamItem);
        observation = teamObservation(version);
    }

    /**
     * EA1: selected elements of the version answer with what the version's snapshot stores for their ids. The sticky
     * note stays a sticky note, though its text reads like a cell. The turn stores the ids only.
     */
    @Test
    void shouldAnswerFromTheSelectedElementsAsTheVersionStoresThem() {
        var submitted = ask(
                member,
                List.of(
                        work(String.valueOf(teamItem), version.toString()),
                        element(CELL, version),
                        element(STICKY, version)));

        assertThat(submitted.turn().getAnchors().toString()).doesNotContain(CELL_TEXT, STICKY_TEXT, CELL_LABEL);
        assertThat(situation(member, submitted).orElseThrow())
                .contains(CELL_TEXT, STICKY_TEXT, "\"elementKind\":\"figma.cell\"", "\"elementKind\":\"figma.sticky\"")
                .doesNotContain("\"available\":false");
        assertThat(attachments.check(id(course), member, ConversationAnchors.of(submitted.turn())))
                .allSatisfy(checked -> assertThat(checked.available()).isTrue())
                .extracting(ConversationAnchors.Checked::label)
                .containsExactly(TITLE, CELL_LABEL, "Sticky note");
    }

    /** EA1: as many elements as the limit allows, all held by the version, are all available. */
    @Test
    void shouldAnswerFromAsManyElementsAsTheLimitAllows() {
        String[] ids = elementIds(ConversationAnchors.MAX_ELEMENTS);
        var submitted = ask(member, elementsOf(submitted(teamItem, teammate, ids), ids));

        assertThat(attachments.check(id(course), member, ConversationAnchors.of(submitted.turn())))
                .hasSize(1 + ConversationAnchors.MAX_ELEMENTS)
                .allSatisfy(checked -> assertThat(checked.available()).isTrue());
    }

    /** Row 7b: the reference is stored as ids only, and each context build loads it under the team's scope. */
    @Test
    void shouldStoreOnlyTheReferencesAndLoadTheTeamsEvidenceUnderTheTeamScope() {
        var submitted = ask(member, evidence());

        var stored = submitted.turn().getAnchors();
        assertThat(stored).isNotNull();
        assertThat(stored.toString()).doesNotContain(SUMMARY, TITLE).contains(observation.toString());
        var situation = situation(member, submitted).orElseThrow();
        assertThat(situation)
                .contains(SUMMARY, TITLE, "\"teamId\":\"" + team + "\"")
                .doesNotContain("\"available\":false");
        assertThat(attachments.check(id(course), member, ConversationAnchors.of(submitted.turn())))
                .allSatisfy(checked -> assertThat(checked.available()).isTrue())
                .extracting(ConversationAnchors.Checked::label)
                .containsExactly(TITLE, practiceName());
    }

    enum Refused {
        NOT_A_MEMBER,
        WORKSPACE_ADMIN_OUTSIDE_THE_TEAM,
        ANOTHER_TEAM,
        UNKNOWN_ITEM,
        OBSERVATION_OF_ANOTHER_VERSION,
        OBSERVATION_FIRST,
        TOO_MANY,
        NO_TEAM,
        DUPLICATE,
        NON_CANONICAL_VERSION_ID,
        REVISION_DIFFERS,
        OBSERVATION_FROZEN,
        WORK_SUBMITTER_RESTRICTED,
        WORK_KIND_WITHOUT_OWNER,
        TEAM_MENTOR_OFF,
        ELEMENT_NOT_IN_THE_VERSION,
        ELEMENT_FORGED_FROM_A_STICKY,
        ELEMENT_OF_ANOTHER_VERSION,
        ELEMENT_REVISION_DIFFERS,
        ELEMENT_FIRST,
        ELEMENT_AFTER_AN_OBSERVATION,
        ELEMENT_DUPLICATE,
        TOO_MANY_ELEMENTS,
        ELEMENT_ID_TOO_LONG,
        ELEMENT_OF_ANOTHER_TEAMS_VERSION,
        ELEMENT_OF_ANOTHER_TEAMS_VERSION_NAMING_THAT_TEAM,
        /** Last, because an ended version stays ended. */
        ENDED_VERSION
    }

    /**
     * Intake: any failed anchor gives the one fixed answer, before anything of the question is stored. Before each
     * refusal the member can still attach the whole selection, so nothing but the refused case can refuse.
     */
    @Test
    void shouldRefuseWithTheOneFixedAnswerAndStoreNothing() {
        for (Refused refused : Refused.values()) {
            assertThat(attachments.check(id(course), member, selected()))
                    .as("before %s", refused)
                    .allSatisfy(checked -> assertThat(checked.available()).isTrue());
            long asker = member;
            List<ConversationAnchors.Anchor> anchors = selected();
            Runnable undo = () -> {};
            switch (refused) {
                case NOT_A_MEMBER -> asker = account();
                case WORKSPACE_ADMIN_OUTSIDE_THE_TEAM -> asker = account(WorkspaceRole.ADMIN);
                case ANOTHER_TEAM -> anchors = withTeam(anchors, team(member));
                case UNKNOWN_ITEM -> anchors = List.of(work(String.valueOf(teamItem + 1000), version.toString()));
                case OBSERVATION_OF_ANOTHER_VERSION -> {
                    UUID other = version(teamItem, teammate);
                    anchors = List.of(work(String.valueOf(teamItem), other.toString()), observed(observation));
                }
                case ENDED_VERSION -> end("WITHDRAWN");
                case OBSERVATION_FIRST -> anchors = List.of(observed(observation), anchors.getFirst());
                case TOO_MANY ->
                    anchors = List.of(
                            anchors.getFirst(),
                            observed(observation),
                            observed(teamObservation(version)),
                            observed(teamObservation(version)),
                            observed(teamObservation(version)));
                case NO_TEAM -> anchors = withTeam(anchors, null);
                case DUPLICATE -> anchors = List.of(anchors.getFirst(), observed(observation), observed(observation));
                case NON_CANONICAL_VERSION_ID ->
                    // UUID.fromString reads this spelling too, as the same version.
                    anchors = List.of(
                            work(String.valueOf(teamItem), version.toString().toUpperCase(Locale.ROOT)));
                case REVISION_DIFFERS ->
                    anchors = List.of(
                            anchors.getFirst(),
                            new ConversationAnchors.Anchor(
                                    ConversationAnchors.Kind.OBSERVATION,
                                    observation.toString(),
                                    UUID.randomUUID().toString(),
                                    team));
                case OBSERVATION_FROZEN -> {
                    UUID request = freeze(observation, "ERASING");
                    undo = () -> jdbc.update("DELETE FROM person_data_request WHERE id = ?", request);
                }
                case WORK_SUBMITTER_RESTRICTED -> {
                    UUID restriction = restrictSubmitter();
                    undo = () -> jdbc.update("DELETE FROM identity_restriction WHERE id = ?", restriction);
                    anchors = List.of(anchors.getFirst());
                }
                case WORK_KIND_WITHOUT_OWNER -> {
                    long unownedItem = teamItem(team, "team.unowned");
                    UUID unownedVersion = version(unownedItem, teammate);
                    anchors = List.of(work(String.valueOf(unownedItem), unownedVersion.toString()));
                }
                case TEAM_MENTOR_OFF -> {
                    teamMentor(false);
                    undo = () -> teamMentor(true);
                }
                case ELEMENT_NOT_IN_THE_VERSION -> anchors = List.of(anchors.getFirst(), element("99:99", version));
                case ELEMENT_FORGED_FROM_A_STICKY ->
                    anchors = List.of(anchors.getFirst(), element(FORGED_CELL, version));
                case ELEMENT_OF_ANOTHER_VERSION -> {
                    submitted(teamItem, teammate, "11:77");
                    anchors = List.of(anchors.getFirst(), element("11:77", version));
                }
                case ELEMENT_REVISION_DIFFERS ->
                    anchors = List.of(anchors.getFirst(), element(CELL, version(teamItem, teammate)));
                case ELEMENT_FIRST -> anchors = List.of(element(CELL, version), anchors.getFirst());
                case ELEMENT_AFTER_AN_OBSERVATION ->
                    anchors = List.of(anchors.getFirst(), observed(observation), element(CELL, version));
                case ELEMENT_DUPLICATE ->
                    anchors = List.of(anchors.getFirst(), element(CELL, version), element(CELL, version));
                case TOO_MANY_ELEMENTS -> {
                    // Every id is held by the version, so only the limit can refuse.
                    String[] ids = elementIds(ConversationAnchors.MAX_ELEMENTS + 1);
                    anchors = elementsOf(submitted(teamItem, teammate, ids), ids);
                }
                case ELEMENT_OF_ANOTHER_TEAMS_VERSION, ELEMENT_OF_ANOTHER_TEAMS_VERSION_NAMING_THAT_TEAM -> {
                    UUID otherTeam = team(teammate);
                    long otherItem = teamItem(otherTeam, "team.board");
                    UUID otherVersion = submitted(otherItem, teammate, "11:500");
                    // The element exists in that team's version: only the team boundary can refuse it.
                    assertThat(snapshotElements.elements(
                                    id(course), new SubmittedVersions.Ref(otherItem, otherVersion), List.of("11:500")))
                            .containsKey("11:500");
                    UUID named = refused == Refused.ELEMENT_OF_ANOTHER_TEAMS_VERSION ? team : otherTeam;
                    anchors = List.of(
                            new ConversationAnchors.Anchor(
                                    ConversationAnchors.Kind.WORK_ITEM,
                                    String.valueOf(otherItem),
                                    otherVersion.toString(),
                                    named),
                            new ConversationAnchors.Anchor(
                                    ConversationAnchors.Kind.ELEMENT, "11:500", otherVersion.toString(), named));
                }
                case ELEMENT_ID_TOO_LONG ->
                    anchors = List.of(
                            anchors.getFirst(), element("1".repeat(ConversationAnchors.MAX_ID_LENGTH + 1), version));
            }
            long reader = asker;
            var finalAnchors = anchors;

            assertThatThrownBy(() -> ask(reader, finalAnchors))
                    .as("%s", refused)
                    .isInstanceOfSatisfying(
                            ConversationRejectedException.class,
                            rejected -> assertThat(rejected.reason())
                                    .isEqualTo(ConversationRejectedException.Reason.ANCHOR_UNAVAILABLE))
                    .hasMessage(ConversationRejectedException.Reason.ANCHOR_UNAVAILABLE.userMessage());
            assertThat(count("SELECT count(*) FROM conversation WHERE workspace_id = ? AND account_id = ?", reader))
                    .as("%s", refused)
                    .isZero();
            assertThat(count(
                            "SELECT count(*) FROM conversation_turn t JOIN conversation c ON c.id = t.conversation_id"
                                    + " WHERE c.workspace_id = ? AND c.account_id = ?",
                            reader))
                    .as("%s", refused)
                    .isZero();
            undo.run();
        }
    }

    @Test
    void shouldWithholdAStoredWorkOnlyAnchorWhenItsSubmitterBecomesRestricted() {
        var submitted = ask(member, List.of(evidence().getFirst()));
        assertThat(situation(member, submitted).orElseThrow()).contains(TITLE);
        answer(submitted);
        assertThat(used(member))
                .extracting(ConversationAnchorUseDTO::available, ConversationAnchorUseDTO::label)
                .containsExactly(tuple(true, TITLE));

        UUID restriction = restrictSubmitter();

        assertUnavailable(member, submitted, "a restricted submitter");
        assertThat(used(member))
                .extracting(ConversationAnchorUseDTO::available, ConversationAnchorUseDTO::label)
                .containsExactly(tuple(false, null));

        jdbc.update("DELETE FROM identity_restriction WHERE id = ?", restriction);
        assertThat(situation(member, submitted).orElseThrow()).contains(TITLE);
        assertThat(used(member))
                .extracting(ConversationAnchorUseDTO::available, ConversationAnchorUseDTO::label)
                .containsExactly(tuple(true, TITLE));
    }

    private UUID restrictSubmitter() {
        return databaseTestUtils.erase(provider, "ask-" + teammate, "");
    }

    enum Ended {
        WITHDRAWN,
        ERASED,
        EXPIRED,
        ITEM_REMOVED,
        TEAM_REMOVED,
        TEAM_MENTOR_TURNED_OFF,
        /** Last, because the member keeps no right to ask again. */
        ACCOUNT_BLOCKED
    }

    /**
     * Each build and each read check again: an ended version, a removed item or team, a blocked account, or a team
     * mentor turned off read as unavailable. Each case has a team's work of its own.
     */
    @Test
    void shouldReadTheReferenceAsUnavailableWithNoTeamTextOnceItEnds() {
        for (Ended ended : Ended.values()) {
            teamWork();
            var submitted = ask(member, selected());
            assertThat(situation(member, submitted).orElseThrow())
                    .as("before %s", ended)
                    .contains(SUMMARY, TITLE)
                    .doesNotContain("\"available\":false");

            switch (ended) {
                case WITHDRAWN, ERASED, EXPIRED -> end(ended.name());
                case ITEM_REMOVED ->
                    jdbc.update(
                            "UPDATE team_item SET removed_at = now() WHERE id = ? AND workspace_id = ?",
                            teamItem,
                            id(course));
                case TEAM_REMOVED ->
                    jdbc.update(
                            "UPDATE project_team SET removed_at = now() WHERE id = ? AND workspace_id = ?",
                            team,
                            id(course));
                case ACCOUNT_BLOCKED -> jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", member);
                case TEAM_MENTOR_TURNED_OFF -> teamMentor(false);
            }

            assertUnavailable(member, submitted, ended.name());
            teamMentor(true);
            // A conversation holds three waiting questions at most.
            turns.stop(id(course), submitted.turn().getId());
        }
    }

    /** Row 7c: after the member leaves, their next build and read hold none of the team's text. */
    @Test
    void shouldHoldNoTeamTextWhenTheMemberLeftBeforeTheTurnLoads() {
        var submitted = ask(member, evidence());

        jdbc.update(
                "DELETE FROM project_team_member WHERE team_id = ? AND account_id = ? AND workspace_id = ?",
                team,
                member,
                id(course));

        assertUnavailable(member, submitted, "a member who left");
        assertThat(situation(teammate, submitted).orElseThrow())
                .as("a current member still reads the same reference")
                .contains(SUMMARY);
    }

    /**
     * A current member reads the team's whole history (ADR 0167 decision 3), also an observation sealed before they
     * joined.
     */
    @Test
    void shouldLoadAnObservationSealedBeforeTheMemberJoined() {
        long joiner = account();
        jdbc.update(
                "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                        + " VALUES (gen_random_uuid(), ?, ?, ?, now() + interval '1 hour')",
                id(course),
                team,
                joiner);

        var submitted = ask(joiner, evidence());

        assertThat(situation(joiner, submitted).orElseThrow())
                .contains(SUMMARY, TITLE)
                .doesNotContain("\"available\":false");
    }

    /** #5223: an observation that an active erasure froze is held back until the erasure ends; the work stays. */
    @Test
    void shouldHoldBackAnObservationThatAnActiveErasureFroze() {
        var submitted = ask(member, evidence());
        for (String state : List.of("ERASING", "FAILED")) {
            UUID request = freeze(observation, state);

            assertThat(situation(member, submitted).orElseThrow())
                    .as(state)
                    .contains(TITLE, "\"available\":false")
                    .doesNotContain(SUMMARY, observation.toString());
            assertThat(attachments.check(id(course), member, ConversationAnchors.of(submitted.turn())))
                    .extracting(ConversationAnchors.Checked::available)
                    .containsExactly(true, false);

            jdbc.update("DELETE FROM person_data_request WHERE id = ?", request);
            assertThat(situation(member, submitted).orElseThrow())
                    .as("the same reference once no erasure holds the observation")
                    .contains(SUMMARY);
        }
    }

    /** Each read of what an answer used checks the references again, as the conversation's owner may read them now. */
    @Test
    void shouldGiveTheReferencesInWhatTheAnswerUsedAsTheOwnerMayReadThemNow() {
        answer(ask(member, evidence()));

        assertThat(used(member))
                .extracting(ConversationAnchorUseDTO::available, ConversationAnchorUseDTO::label)
                .containsExactly(tuple(true, TITLE), tuple(true, practiceName()));

        jdbc.update(
                "DELETE FROM project_team_member WHERE team_id = ? AND account_id = ? AND workspace_id = ?",
                team,
                member,
                id(course));

        assertThat(used(member))
                .extracting(ConversationAnchorUseDTO::available, ConversationAnchorUseDTO::label)
                .containsExactly(tuple(false, null), tuple(false, null));
    }

    /**
     * Team work uses only the course-approved model: the workspace's conversation model without a person, the
     * strictest one it binds. A person whose own choice routes the turn to another model gets the one fixed answer and
     * stores nothing; a person on the course's model is admitted, and the build gives that model the evidence.
     */
    @Test
    void shouldAdmitTeamEvidenceOnlyForATurnOnTheCoursesModel() {
        conversationBinding(DataHandlingTier.CLOUD);
        choose(member, AiChoice.CLOUD);

        assertThatThrownBy(() -> ask(member, evidence()))
                .isInstanceOfSatisfying(
                        ConversationRejectedException.class,
                        rejected -> assertThat(rejected.reason())
                                .isEqualTo(ConversationRejectedException.Reason.ANCHOR_UNAVAILABLE));
        assertThat(count("SELECT count(*) FROM conversation WHERE workspace_id = ? AND account_id = ?", member))
                .isZero();

        choose(member, AiChoice.IN_HOUSE_ONLY);
        assertThat(build(member, ask(member, evidence()))).contains(SUMMARY, TITLE);
    }

    /**
     * The attempt's admitted model decides at the build, right before the call: a choice that changed after the send
     * leaves the call with no team evidence.
     */
    @Test
    void shouldGiveNoTeamEvidenceToTheCallWhenTheChoiceChangedAfterTheSend() {
        conversationBinding(DataHandlingTier.CLOUD);
        choose(member, AiChoice.IN_HOUSE_ONLY);
        var submitted = ask(member, evidence());

        choose(member, AiChoice.CLOUD);

        assertThat(build(member, submitted))
                .contains("\"available\":false")
                .doesNotContain(SUMMARY, TITLE, team.toString(), observation.toString(), version.toString());
    }

    /** Nothing from the personal turn reaches the team: the team's thread gets no row and no text of it. */
    @Test
    void shouldWriteNothingOfThePersonalTurnIntoTheTeamsPlace() {
        UUID thread = teamThread();
        long messages = count("SELECT count(*) FROM team_message WHERE workspace_id = ? AND team_id = ?", team);

        var submitted = ask(member, evidence(), "CANARY-PERSONAL what should I change?");
        assertThat(situation(member, submitted))
                .as("the personal turn read the team's evidence")
                .isPresent();
        answer(submitted);

        assertThat(count("SELECT count(*) FROM team_message WHERE workspace_id = ? AND team_id = ?", team))
                .isEqualTo(messages);
        assertThat(count(
                        "SELECT count(*) FROM team_message WHERE workspace_id = ? AND body LIKE ?",
                        "%CANARY-PERSONAL%"))
                .isZero();
        assertThat(count("SELECT last_seq FROM team_thread WHERE workspace_id = ? AND id = ?", thread))
                .isEqualTo(1);
    }

    /** Nothing from a team turn reaches a personal one: the reference reads the review, never the team's thread. */
    @Test
    void shouldLoadNoTeamDiscussionIntoAPersonalTurn() {
        teamThread();

        var anchored = ask(member, evidence());
        var plain = ask(member, List.of());

        assertThat(situation(member, anchored).orElseThrow()).contains(SUMMARY).doesNotContain("CANARY-TEAM-THREAD");
        assertThat(situation(member, plain)).isEmpty();
        for (var turn : List.of(anchored, plain)) {
            assertThat(situations.render(id(course), turn.turn().getId(), ZoneOffset.UTC))
                    .as("the conversation's own situation around the attachments")
                    .doesNotContain("CANARY-TEAM-THREAD");
        }
    }

    @Test
    void shouldRefuseARevokedBuildAndFailTheRebuiltTurnWithoutItsEvidence() {
        choose(member, AiChoice.IN_HOUSE_ONLY);
        var prepared = prepare(member, ask(member, evidence()));
        var running = prepared.running();
        assertThat(prepared.situation()).contains(TITLE, SUMMARY);

        teamMentor(false);
        assertThat(handoff(prepared)).as("the build still carries team text").isFalse();
        var rebuilt = render(member, running);
        assertThat(rebuilt.situation()).contains("\"available\":false").doesNotContain(TITLE, SUMMARY);
        assertThat(handoff(rebuilt))
                .as("the same attempt can receive the safe rebuild")
                .isTrue();
        assertThat(handoff(prepared)).as("the older build still cannot leave").isFalse();

        // If a refused handoff left an edge, restoring access would admit the missing-evidence claim.
        teamMentor(true);
        var reply = quoting(rebuilt.situation());
        finish(running, reply);
        assertContextChanged(running.getId(), reply);
    }

    @Test
    void shouldWithholdTheWholeSelectionWhenOnlyOneObservationIsFrozen() {
        choose(member, AiChoice.IN_HOUSE_ONLY);
        var submitted = ask(member, selected());
        UUID request = freeze(observation, "ERASING");
        assertThat(attachments.check(id(course), member, ConversationAnchors.of(submitted.turn())))
                .extracting(ConversationAnchors.Checked::available)
                .containsExactly(true, true, false);

        var read = read(member, submitted);
        assertThat(read.situation())
                .contains("\"available\":false")
                .doesNotContain("\"available\":true", TITLE, CELL_TEXT, SUMMARY, version.toString());
        jdbc.update("DELETE FROM person_data_request WHERE id = ?", request);
        var reply = quoting(read.situation());
        finish(read.running(), reply);
        assertContextChanged(read.running().getId(), reply);
    }

    @Test
    void shouldRejectAnUnreadableExtraAnchorEvenWhenAllParsedAnchorsStillResolve() {
        choose(member, AiChoice.IN_HOUSE_ONLY);
        var read = read(member, ask(member, evidence()));
        // A newer writer stored a kind this reader cannot parse. The original, readable anchors stay intact.
        assertThat(jdbc.update("""
                UPDATE conversation_turn SET anchors = anchors || '[{"kind":"UNKNOWN"}]'::jsonb
                WHERE workspace_id = ? AND id = ?
                """, id(course), read.running().getId())).isOne();

        var reply = quoting(read.situation());
        finish(read.running(), reply);
        assertContextChanged(read.running().getId(), reply);
    }

    @Test
    void shouldRejectAnInvalidOrDifferentVersionOfTheSameItem() {
        choose(member, AiChoice.IN_HOUSE_ONLY);
        for (String revision : List.of("not-a-version", "00000000-0000-4000-8000-000000000001")) {
            var read = read(member, ask(member, evidence()));
            assertThat(jdbc.update("""
                    UPDATE basis_source_edge SET source_revision = ?
                    WHERE workspace_id = ? AND basis_id = ? AND source_kind = 'TEAM_EVIDENCE' AND source_id = ?
                    """, revision, id(course), read.running().getBasisId(), teamItem))
                    .isOne();

            var reply = quoting(read.situation());
            finish(read.running(), reply);
            assertContextChanged(read.running().getId(), reply);
        }
    }

    @Test
    void shouldRejectThePreviousAttemptsBasisEvenWhenItsWorkIsStillAvailable() {
        choose(member, AiChoice.IN_HOUSE_ONLY);
        var first = read(member, ask(member, evidence())).running();
        UUID previous = Objects.requireNonNull(first.getBasisId());
        transactions.executeWithoutResult(
                status -> assertThat(basis.lostSource(id(course), previous)).isFalse());

        claims.takeBackUnbilled(first);
        var next = claims.claim(first);
        assertThat(next.getBasisId()).isNotNull().isNotEqualTo(previous);
        transactions.executeWithoutResult(
                status -> assertThat(basis.lostSource(id(course), previous)).isTrue());
    }

    @Test
    void shouldWithholdTheAnswerWhenTheCurrentModelChangesAfterHandoff() {
        conversationBinding(DataHandlingTier.CLOUD);
        choose(member, AiChoice.IN_HOUSE_ONLY);
        var read = read(member, ask(member, evidence()));
        assertThat(read.situation()).contains(SUMMARY);
        choose(member, AiChoice.CLOUD);

        var reply = quoting(read.situation());
        finish(read.running(), reply);
        assertContextChanged(read.running().getId(), reply);
    }

    @Test
    void shouldHoldTheSubmittedVersionUntilTheHandoffAndTheAnswerCommit() {
        choose(member, AiChoice.IN_HOUSE_ONLY);
        var prepared = prepare(member, ask(member, evidence()));
        transactions.executeWithoutResult(status -> {
            assertThat(handoff(prepared)).isTrue();
            assertWithdrawalMustWait();
        });
        assertThat(lockableVersions()).as("after the handoff").containsExactly(version);

        transactions.executeWithoutResult(status -> {
            finish(prepared.running(), quoting(prepared.situation()));
            assertWithdrawalMustWait();
        });
        assertThat(lockableVersions()).as("after the answer").containsExactly(version);
    }

    @Test
    void shouldStoreAndShowTheAnswerWhileTeamEvidenceStaysAvailable() {
        choose(member, AiChoice.IN_HOUSE_ONLY);
        var read = read(member, ask(member, evidence()));
        var reply = quoting(read.situation());
        assertThat(reply).contains(SUMMARY);
        finish(read.running(), reply);

        UUID turnId = read.running().getId();
        assertThat(timeline.turn(id(course), member, turnId).status()).isEqualTo(ConversationTurn.Status.DONE);
        assertThat(storedAnswer(turnId)).contains(reply);
        var answerId = turns.findAnswer(id(course), turnId).orElseThrow().answerEntryId();
        assertThat(timeline.entry(id(course), member, Objects.requireNonNull(answerId))
                        .text())
                .isEqualTo(reply);
    }

    /** A separate writer can lock the version only after the handoff or end transaction commits. */
    private void assertWithdrawalMustWait() {
        var other = new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager()));
        other.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        other.executeWithoutResult(writer -> assertThat(lockableVersions()).isEmpty());
    }

    private List<@Nullable UUID> lockableVersions() {
        return jdbc.queryForList("""
                SELECT id FROM team_item_version WHERE workspace_id = ? AND id = ? FOR UPDATE SKIP LOCKED
                """, UUID.class, id(course), version);
    }

    /** When the attached evidence is revoked, relative to the turn that reads it. */
    enum Revoked {
        BEFORE_THE_READ,
        DURING_THE_TURN
    }

    /**
     * The attempt fails if it could not read the evidence or lost it before storing the answer. The developer's
     * question stays. Revocation of copies already stored by a completed turn belongs to #5881.
     */
    @ParameterizedTest
    @EnumSource(Revoked.class)
    void shouldDeliverNoAnswerThatRepeatsRevokedEvidence(Revoked revoked) {
        choose(member, AiChoice.IN_HOUSE_ONLY);
        var submitted = ask(member, evidence(), "CANARY-QUESTION what does our review say?");
        UUID turnId = submitted.turn().getId();
        if (revoked == Revoked.BEFORE_THE_READ) expire();
        var read = read(member, submitted);
        if (revoked == Revoked.BEFORE_THE_READ) {
            assertThat(read.situation()).contains("\"available\":false").doesNotContain(SUMMARY);
        } else {
            assertThat(read.situation()).contains(SUMMARY);
        }
        // The model has composed its answer from its last read. A partial reply must wait for the same final check.
        String reply = quoting(read.situation());
        boolean sent;
        // An erasure of another test would refuse the partial answer too, so none runs meanwhile.
        try (var _ = copies.capture()) {
            sent = turns.updatePartial(
                    id(course),
                    turnId,
                    read.running().getAttempt(),
                    Objects.requireNonNull(read.running().getRunId()),
                    ConversationPartialUpdates.whole(
                            JsonNodeFactory.instance.objectNode().put("text", reply)));
        }
        if (revoked == Revoked.DURING_THE_TURN) expire();
        finish(read.running(), reply);

        UUID answerId = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM conversation_entry WHERE workspace_id = ? AND turn_id = ? AND kind = 'ANSWER'",
                UUID.class,
                id(course),
                turnId));
        var shown = timeline.entries(id(course), member, null, ConversationTimeline.DEFAULT_PAGE)
                .content();
        assertThat(shown)
                .filteredOn(entry -> turnId.equals(entry.turnId()))
                .extracting(ConversationEntryDTO::kind, ConversationEntryDTO::text)
                .containsExactly(tuple(ConversationEntryDTO.Kind.USER, "CANARY-QUESTION what does our review say?"));
        var replay = timeline.liveEntry(id(course), member, answerId).orElseThrow();
        assertThat(replay.deleted()).isTrue();
        assertThat(replay.text()).isEmpty();
        assertThat(sent).as("a partial answer reached the ledger").isFalse();
        assertContextChanged(turnId, reply);
    }

    private void assertContextChanged(UUID turnId, String reply) {
        var failed = timeline.turn(id(course), member, turnId);
        assertThat(failed.status()).isEqualTo(ConversationTurn.Status.FAILED);
        assertThat(failed.failureReason()).isEqualTo(ConversationTurn.FailureReason.CONTEXT_ERASED);
        assertThat(failed.error()).isEqualTo("Some information Hephaestus needed to answer was no longer available.");
        assertThat(storedAnswer(turnId)).doesNotContain(reply, SUMMARY);
        assertThat(turns.findAnswer(id(course), turnId).orElseThrow().answerEntryId())
                .isNull();
    }

    private String storedAnswer(UUID turnId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT concat(text, search_text, payload) FROM conversation_entry"
                        + " WHERE workspace_id = ? AND turn_id = ? AND kind = 'ANSWER'",
                String.class,
                id(course),
                turnId));
    }

    /**
     * The version passes its expiry date, and the production sweeps run: one ends the version and deletes its content,
     * the other removes the content of its review's results (ADR 0165).
     */
    private void expire() {
        end("EXPIRED");
        ReflectionTestUtils.invokeMethod(beans.getBean("teamVersionExpirySweeper"), "sweepNow");
        OwnEndedVersionSweeper.sweep(id(course), beans);
        assertThat(jdbc.queryForObject(
                        "SELECT state FROM team_item_version WHERE id = ? AND workspace_id = ?",
                        String.class,
                        version,
                        id(course)))
                .as("the sweep ended the version")
                .isEqualTo("EXPIRED");
    }

    /** A model's answer that repeats the observation its situation gave it, or says that none was available. */
    private static String quoting(String situation) {
        return situation.contains(SUMMARY)
                ? "Your team's review says: " + SUMMARY
                : "That evidence is no longer available to you.";
    }

    private void assertUnavailable(long reader, ConversationTurnService.Submission submitted, String why) {
        var situation = situation(reader, submitted).orElseThrow();
        assertThat(situation)
                .as(why)
                .contains("\"available\":false")
                .doesNotContain(
                        SUMMARY, TITLE, CELL_TEXT, CELL, team.toString(), observation.toString(), version.toString());
        assertThat(attachments.check(id(course), reader, ConversationAnchors.of(submitted.turn())))
                .as(why)
                .allSatisfy(checked -> {
                    assertThat(checked.available()).isFalse();
                    assertThat(checked.label()).isNull();
                    assertThat(checked.element()).isNull();
                    assertThat(checked.observation()).isNull();
                });
    }

    private ConversationTurnService.Submission ask(long account, List<ConversationAnchors.Anchor> anchors) {
        return ask(account, anchors, "Which part of our v1 should I look at?");
    }

    private ConversationTurnService.Submission ask(
            long account, List<ConversationAnchors.Anchor> anchors, String text) {
        return questions.ask(
                id(course),
                account,
                new ConversationTurnRequestDTO(
                        UUID.randomUUID(),
                        text,
                        null,
                        null,
                        anchors.stream()
                                .map(anchor -> new ConversationTurnAnchorDTO(
                                        anchor.kind(), anchor.id(), anchor.revision(), anchor.teamId()))
                                .toList()));
    }

    /** Claims the submitted turn and ends it with one answer, as a finished run does. */
    private void answer(ConversationTurnService.Submission submitted) {
        choose(member, AiChoice.IN_HOUSE_ONLY);
        finish(read(member, submitted).running(), "Look at the fallback of the route.");
    }

    /** Ends the running attempt with one answer, as a finished run does. */
    private void finish(ConversationTurn running, String text) {
        turns.end(
                running.getWorkspaceId(),
                running.getId(),
                running.getAttempt(),
                Objects.requireNonNull(running.getRunId()),
                new ConversationTurnService.Ending(
                        ConversationTurn.Status.DONE,
                        List.of(ConversationLedgerFixtures.answer(ConversationLedgerFixtures.piId(), text)),
                        null,
                        null));
    }

    /** The attachments of the answer in the main conversation, as the conversation's timeline gives them. */
    private List<ConversationAnchorUseDTO> used(long reader) {
        return timeline.entries(id(course), reader, null, ConversationTimeline.DEFAULT_PAGE).content().stream()
                .filter(entry -> entry.kind() == ConversationEntryDTO.Kind.ANSWER)
                .map(entry -> Objects.requireNonNull(entry.used()).anchors())
                .findFirst()
                .orElseThrow();
    }

    /**
     * The situation that the turn's first attempt gives its model: the turn starts as on a worker, so its admission
     * routes it on the person's choice now, and the build reads that admitted model.
     */
    private String build(long account, ConversationTurnService.Submission submitted) {
        return read(account, submitted).situation();
    }

    /** The turn's first attempt, still running, and the situation that its build gave the model. */
    private record Read(ConversationTurn running, String situation, List<ConversationBasis.Source> sources) {}

    private Read read(long account, ConversationTurnService.Submission submitted) {
        var prepared = prepare(account, submitted);
        assertThat(handoff(prepared)).isTrue();
        return prepared;
    }

    private boolean handoff(Read prepared) {
        return Boolean.TRUE.equals(transactions.execute(
                status -> contexts.bindSources(id(course), prepared.running().getId(), prepared.sources())));
    }

    private Read prepare(long account, ConversationTurnService.Submission submitted) {
        ConversationTurn started = ConversationTurnStarts.start(
                        beans,
                        ConversationTurnStarts.routing(beans, metrics),
                        id(course),
                        submitted.turn().getConversationId())
                .orElseThrow()
                .turn();
        assertThat(started.getId()).isEqualTo(submitted.turn().getId());
        ConversationTurn running =
                turnRows.findByIdAndWorkspaceId(started.getId(), id(course)).orElseThrow();
        return render(account, running);
    }

    private Read render(long account, ConversationTurn running) {
        var model = ConversationTurnAdmission.read(running.getAdmission(), LlmPriceJson::isPrice)
                .orElseThrow()
                .route();
        // Created through the factory, so its transaction proxy applies as on a worker.
        TurnSituation situation = beans.getAutowireCapableBeanFactory().createBean(TurnSituation.class);
        var sources = new ArrayList<ConversationBasis.Source>();
        var text = situation.render(
                new TurnAttempt(
                        running.getId(),
                        id(course),
                        account,
                        running.getConversationId(),
                        running.getAttempt(),
                        Objects.requireNonNull(running.getRunId())),
                ZoneOffset.UTC,
                model,
                Optional.empty(),
                sources);
        return new Read(running, text, List.copyOf(sources));
    }

    /** A conversation binding of the workspace to a new model of {@code tier}. */
    private void conversationBinding(DataHandlingTier tier) {
        String slug = "ask-" + tier.name().toLowerCase(Locale.ROOT) + "-" + UUID.randomUUID();
        var connection = connections.save(LlmCatalogTestFixtures.connection(slug));
        LlmModel model = LlmCatalogTestFixtures.model(connection, slug, slug);
        model.setDataHandling(
                switch (tier) {
                    case IN_HOUSE -> DataHandlingFacts.of(LlmDataOperator.OWN_ORGANISATION, null);
                    case CLOUD -> DataHandlingFacts.of(LlmDataOperator.PROVIDER, null);
                    case UNDECLARED -> new DataHandlingFacts();
                });
        model = models.save(model);
        var price = new LlmModelPrice();
        price.setModel(model);
        price.setPricingMode(PricingMode.NO_CHARGE);
        price.setNote("No charge for the test model.");
        price.setEffectiveFrom(Instant.now());
        prices.saveAndFlush(price);
        var binding = new WorkspaceModelAssignment();
        binding.setWorkspaceId(course.getId());
        binding.setPurpose(ModelPurpose.CONVERSATION);
        binding.setDataHandlingTier(tier);
        binding.setInstanceModel(model);
        binding.setEnabled(true);
        bindings.saveAndFlush(binding);
    }

    private void choose(long account, AiChoice choice) {
        jdbc.update("UPDATE account SET ai_choice = ?, ai_choice_at = now() WHERE id = ?", choice.name(), account);
    }

    /** The team AI rule (ADR 0165): a workspace permits a model to read its team work while the team mentor is on. */
    private void teamMentor(boolean on) {
        jdbc.update("UPDATE workspace SET team_mentor_enabled = ? WHERE id = ?", on, id(course));
    }

    /** An active erasure request that froze {@code result} (#5223). */
    private UUID freeze(UUID result, String state) {
        UUID request = FrozenResults.freeze(jdbc, state, id(course), result);
        freeze = request;
        return request;
    }

    private Optional<String> situation(long reader, ConversationTurnService.Submission submitted) {
        return attachments.situation(id(course), submitted.turn().getId(), reader, true, new ArrayList<>());
    }

    private List<ConversationAnchors.Anchor> evidence() {
        return List.of(work(String.valueOf(teamItem), version.toString()), observed(observation));
    }

    /** The work, one of its elements and an observation, as the Figma Ask attaches a selection. */
    private List<ConversationAnchors.Anchor> selected() {
        return List.of(
                work(String.valueOf(teamItem), version.toString()), element(CELL, version), observed(observation));
    }

    private static String[] elementIds(int count) {
        String[] ids = new String[count];
        for (int index = 0; index < count; index++) ids[index] = "11:" + (100 + index);
        return ids;
    }

    /** The work at {@code versionId}, then each of the elements, as one question attaches them. */
    private List<ConversationAnchors.Anchor> elementsOf(UUID versionId, String... ids) {
        List<ConversationAnchors.Anchor> anchors =
                new ArrayList<>(List.of(work(String.valueOf(teamItem), versionId.toString())));
        for (String id : ids) anchors.add(element(id, versionId));
        return anchors;
    }

    private ConversationAnchors.Anchor element(String elementId, UUID versionId) {
        return new ConversationAnchors.Anchor(ConversationAnchors.Kind.ELEMENT, elementId, versionId.toString(), team);
    }

    /**
     * A new version of the item with its main snapshot and elements, in one transaction, as a submission writes them:
     * the database takes a snapshot and its elements only with their new version.
     */
    private UUID submitted(long teamItemId, long account, String... only) {
        return Objects.requireNonNull(transactions.execute(status -> {
            UUID id = version(teamItemId, account);
            elements(id, only);
            return id;
        }));
    }

    /**
     * A main snapshot of the version with a table, one of its cells and a sticky note whose text reads like another
     * cell, or with the given element ids only. It runs in the version's own transaction.
     */
    private void elements(UUID versionId, String... only) {
        UUID snapshot = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_snapshot(id, workspace_id, version_id, snapshot_key, role, entry_route, content,"
                        + " media_type, content_sha256, source_how, limitations) VALUES (?, ?, ?, 'board', 'MAIN',"
                        + " 'PLUGIN_CAPTURE', 'board'::bytea, 'application/json',"
                        + " encode(sha256('board'::bytea), 'hex'), 'MEMBER_SUPPLIED', '[]')",
                snapshot,
                id(course),
                versionId);
        if (only.length > 0) {
            for (int index = 0; index < only.length; index++)
                element(snapshot, only[index], "figma.sticky", "Sticky note", "Sticky note: other", index + 1);
            return;
        }
        element(snapshot, "11:2", "figma.table", "Table, 1 rows × 1 columns", "Table: Goal", 1);
        element(snapshot, CELL, "figma.cell", CELL_LABEL, CELL_TEXT, 2);
        element(snapshot, STICKY, "figma.sticky", "Sticky note", STICKY_TEXT, 3);
    }

    private void element(UUID snapshot, String elementId, String kind, String label, String text, int line) {
        jdbc.update(
                "INSERT INTO team_element(id, workspace_id, snapshot_id, element_id, kind, label, text, first_line,"
                        + " last_line) VALUES (gen_random_uuid(), ?, ?, ?, ?, ?, ?, ?, ?)",
                id(course),
                snapshot,
                elementId,
                kind,
                label,
                text,
                line,
                line);
    }

    private ConversationAnchors.Anchor work(String id, String revision) {
        return new ConversationAnchors.Anchor(ConversationAnchors.Kind.WORK_ITEM, id, revision, team);
    }

    private ConversationAnchors.Anchor observed(UUID result) {
        return new ConversationAnchors.Anchor(
                ConversationAnchors.Kind.OBSERVATION, result.toString(), result.toString(), team);
    }

    private static List<ConversationAnchors.Anchor> withTeam(
            List<ConversationAnchors.Anchor> anchors, @Nullable UUID teamId) {
        return anchors.stream()
                .map(anchor -> new ConversationAnchors.Anchor(anchor.kind(), anchor.id(), anchor.revision(), teamId))
                .toList();
    }

    private void end(String state) {
        if (state.equals("EXPIRED")) {
            jdbc.update(
                    "UPDATE team_item_version SET expires_at = now() - interval '1 second' WHERE id = ?"
                            + " AND workspace_id = ?",
                    version,
                    id(course));
            return;
        }
        jdbc.update(
                "UPDATE team_item_version SET state = ?, title = NULL,"
                        + " submitted_by = CASE WHEN ? = 'ERASED' THEN NULL ELSE submitted_by END"
                        + " WHERE id = ? AND workspace_id = ?",
                state,
                state,
                version,
                id(course));
    }

    private String practiceName() {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT coalesce(v.name, p.slug) FROM result r JOIN practice_version v ON v.id = r.practice_version_id"
                        + " JOIN practice p ON p.id = r.practice_id WHERE r.id = ? AND r.workspace_id = ?",
                String.class,
                observation,
                id(course)));
    }

    private long count(String sql, Object key) {
        return Objects.requireNonNull(jdbc.queryForObject(sql, Long.class, id(course), key));
    }

    /** The team's review thread, with one member message that a personal turn must never read. */
    private UUID teamThread() {
        UUID review = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT review_id FROM result WHERE id = ? AND workspace_id = ?", UUID.class, observation, id(course)));
        UUID thread = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_thread(id, workspace_id, team_id, kind, review_id, last_seq, created_at)"
                        + " VALUES (?, ?, ?, 'REVIEW', ?, 1, now())",
                thread,
                id(course),
                team,
                review);
        jdbc.update(
                "INSERT INTO team_message(id, workspace_id, team_id, thread_id, seq, kind, author_account_id, body,"
                        + " created_at) VALUES (gen_random_uuid(), ?, ?, ?, 1, 'MEMBER', ?, 'CANARY-TEAM-THREAD', now())",
                id(course),
                team,
                thread,
                teammate);
        return thread;
    }

    /** A team review of {@code reviewed}, copied from a personal one, with one observation linked to the team. */
    private UUID teamObservation(UUID reviewed) {
        Result base =
                data.result(scenario, ResultOutcome.DOES_NOT_APPLY, Instant.now(), Instant.now(), reviewed.toString());
        UUID review = UUID.randomUUID();
        jdbc.update("""
                INSERT INTO review SELECT (jsonb_populate_record(NULL::review, to_jsonb(v) || jsonb_build_object(
                  'id', ?::text, 'event_id', NULL, 'request_key', NULL, 'request_digest', NULL, 'item_id', ?::bigint,
                  'audience', 'TEAM', 'audience_team_id', ?::text, 'version_kind', 'SUBMITTED_VERSION',
                  'feedback_producer', 'OBSERVATIONS'))).*
                FROM review v WHERE v.id = ? AND v.workspace_id = ?
                """, review.toString(), item, team.toString(), base.getReviewId(), id(course));
        jdbc.update("""
                INSERT INTO review_practice SELECT (jsonb_populate_record(NULL::review_practice, to_jsonb(p)
                  || jsonb_build_object('review_id', ?::text))).*
                FROM review_practice p WHERE p.review_id = ? AND p.workspace_id = ?
                """, review.toString(), base.getReviewId(), id(course));
        jdbc.update("""
                INSERT INTO review_item SELECT (jsonb_populate_record(NULL::review_item, to_jsonb(m)
                  || jsonb_build_object('review_id', ?::text, 'item_id', ?::bigint, 'state', 'LISTED',
                    'result_id', NULL, 'job_id', NULL, 'staged_payload', NULL, 'staged_attempt', NULL))).*
                FROM review_item m WHERE m.review_id = ? AND m.workspace_id = ?
                """, review.toString(), item, base.getReviewId(), id(course));
        jdbc.update(
                "UPDATE result SET ended_at = recorded_at, end_reason = 'REPLACED' WHERE id = ? AND workspace_id = ?",
                base.getId(),
                id(course));
        UUID result = UUID.randomUUID();
        jdbc.update(
                "WITH copied AS (INSERT INTO result SELECT (jsonb_populate_record(NULL::result, to_jsonb(r)"
                        + " || jsonb_build_object('id', ?::text, 'review_id', ?::text, 'item_id', ?::bigint,"
                        + " 'person_account_id', NULL, 'outcome', 'NOT_MET', 'summary', ?::text,"
                        + " 'ended_at', r.recorded_at, 'end_reason', 'REPLACED',"
                        + " 'evidence', r.evidence - 'inapplicability'))).*"
                        + " FROM result r WHERE r.id = ? AND r.workspace_id = ? RETURNING id, workspace_id)"
                        + " INSERT INTO problem(id, workspace_id, result_id, position, severity, summary,"
                        + " explanation, citations, basis) SELECT gen_random_uuid(), workspace_id, id, 0, 'MINOR',"
                        + " 'The route has no fallback', 'The route has no fallback',"
                        + " '[{\"path\":\"context/board.json\",\"startLine\":1,\"endLine\":1}]'::jsonb,"
                        + " '{\"type\":\"duty\",\"criterionQuote\":\"Plan a fallback\",\"event\":0,"
                        + "\"explanation\":\"The route has no fallback\"}'::jsonb FROM copied",
                result.toString(),
                review.toString(),
                item,
                SUMMARY,
                base.getId(),
                id(course));
        jdbc.update(
                "INSERT INTO team_result(result_id, team_id, workspace_id) VALUES (?, ?, ?)", result, team, id(course));
        return result;
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    private long account() {
        return account(WorkspaceRole.MEMBER);
    }

    private long account(WorkspaceRole role) {
        long id = Objects.requireNonNull(accounts.save(AccountFixtures.withStatus("Student", Account.Status.ACTIVE))
                .getId());
        memberships.createMembership(course, id, role);
        // Hephaestus answers nobody who has not chosen an AI.
        choose(id, AiChoice.CLOUD);
        // The conversation's write fence admits only an account with an active identity.
        jdbc.update(
                "INSERT INTO identity(account_id, provider_id, provider_user_key, linked_via) VALUES (?, ?, ?, 'MANUAL')",
                id,
                provider,
                "ask-" + id);
        return id;
    }

    private UUID team(long... accountIds) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO project_team(id, workspace_id, name, created_at) VALUES (?, ?, 'Cups', now())",
                id,
                id(course));
        for (long account : accountIds) {
            jdbc.update(
                    "INSERT INTO project_team_member(id, workspace_id, team_id, account_id, joined_at)"
                            + " VALUES (gen_random_uuid(), ?, ?, ?, now() - interval '1 minute')",
                    id(course),
                    id,
                    account);
        }
        return id;
    }

    private long teamItem(UUID teamId, String kind) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO team_item(workspace_id, team_id, kind, created_at) VALUES (?, ?, ?, now()) RETURNING id",
                Long.class,
                id(course),
                teamId,
                kind));
    }

    /** The Practice Review item of a team item: its kind and the team item's id as its source. */
    private long item(long sourceId) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO item(workspace_id, kind, source_id) VALUES (?, 'team.board', ?) RETURNING id",
                Long.class,
                id(course),
                sourceId));
    }

    private UUID version(long teamItemId, long account) {
        UUID id = UUID.randomUUID();
        jdbc.update(
                "INSERT INTO team_item_version(id, workspace_id, item_id, sequence_number, submitted_by, submitted_at,"
                        + " request_key, state, expires_at, title) VALUES (?, ?, ?, (SELECT count(*) + 1 FROM"
                        + " team_item_version WHERE item_id = ? AND workspace_id = ?), ?, now(), gen_random_uuid(),"
                        + " 'AVAILABLE', now() + interval '30 days', ?)",
                id,
                id(course),
                teamItemId,
                teamItemId,
                id(course),
                account,
                TITLE);
        return id;
    }
}
