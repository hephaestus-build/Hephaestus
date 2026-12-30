package de.tum.cit.aet.hephaestus.mentor.slack.preferences;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.SlackThreadTestSupport;
import de.tum.cit.aet.hephaestus.mentor.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.mentor.slack.events.SlackParticipantConsentService;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.result.ResultRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewItemRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewPracticeRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * A person who disconnected Slack can still withdraw the use of their channel messages on the settings page, which
 * erases what the App Home opt-out erases. Allowing them again needs Slack connected again.
 */
class SlackUserPreferencesAfterDisconnectIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final AtomicLong TEAMS = new AtomicLong(System.nanoTime() % 1_000_000);
    private static final String CHANNEL = "CPREFS";
    private static final String SLACK_USER = "UOWNER";

    @Autowired
    private WebTestClient http;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private SlackParticipantConsentRepository consents;

    @Autowired
    private SlackParticipantConsentService consentService;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private ReviewPracticeRepository assignments;

    @Autowired
    private ReviewItemRepository reviewItems;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private ResultRepository results;

    @Autowired
    private FeedbackRepository feedbacks;

    @Autowired
    private FeedbackBasisRepository bases;

    private Workspace workspace;
    private long account;
    private long otherAccount;
    private String team;

    @BeforeEach
    void connect() {
        User owner = persistUser("prefs-owner-" + System.nanoTime());
        workspace = createWorkspace("prefs-" + System.nanoTime(), "Prefs", "prefs-org", AccountType.ORG, owner);
        User member = persistUser("mentor");
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        account = accountId(member);
        User other = persistUser("prefs-other-" + System.nanoTime());
        TestUserFactory.ensureAccountForUser(accountRepository, identities, other);
        ensureMembership(workspace, other, Membership.WorkspaceRole.MEMBER);
        otherAccount = accountId(other);
        team = "TPREFS" + TEAMS.incrementAndGet();
        var slack = new Connection(
                workspace.getId(), IntegrationKind.SLACK, new SlackConfig(team, "UHEPHAESTUS", null, "Slack", null));
        ConnectionFixtures.reachState(slack, ConnectionState.ACTIVE);
        connections.saveAndFlush(slack);
        link(SLACK_USER, account, Instant.now());
    }

    @Test
    @WithMentorUser
    void shouldListTheWorkspaceAndEraseWhatTheAppHomeErasesWhenTheDisconnectedPersonTurnsMessagesOff() {
        long thread = insertThread(account, otherAccount);
        insertMessage("own.1", account, SLACK_USER);
        insertMessage("own.2", null, SLACK_USER);
        insertMessage("other.1", otherAccount, "UOTHER");
        Practice practice = SlackThreadTestSupport.newPractice(practiceVersions, workspace, "prefs-practice");
        var own = bind(practice, thread, account);
        var others = bind(practice, thread, otherAccount);

        var listed = preferencesOfTeam();
        assertThat(listed).singleElement().satisfies(entry -> {
            assertThat(entry.slackAccountConnected()).isFalse();
            assertThat(entry.channelMessagesAllowed()).isTrue();
            assertThat(entry.personalContext().granted()).isFalse();
        });

        var answer = Objects.requireNonNull(patch(false)
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceSlackPreferencesDTO.class)
                .returnResult()
                .getResponseBody());

        assertThat(answer.channelMessagesAllowed()).isFalse();
        assertThat(answer.slackAccountConnected()).isFalse();
        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, SLACK_USER))
                .isTrue();
        assertThat(messageTimestamps()).containsExactly("other.1");
        assertThat(participants(thread)).containsExactly(otherAccount);
        Awaitility.await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            assertThat(feedbacks.findById(own.feedbackId())).isEmpty();
            assertThat(results.findById(own.resultId())).isEmpty();
        });
        assertThat(feedbacks.findById(others.feedbackId())).isPresent();
        assertThat(results.findById(others.resultId())).isPresent();
        assertThat(preferencesOfTeam()).singleElement().satisfies(entry -> {
            assertThat(entry.slackAccountConnected()).isFalse();
            assertThat(entry.channelMessagesAllowed()).isFalse();
        });
    }

    @Test
    @WithMentorUser
    void shouldEraseThePersonsMessagesWhileTheDataOfTheRemovedAppWaits() {
        insertMessage("own.1", account, SLACK_USER);
        insertMessage("other.1", otherAccount, "UOTHER");
        var removed = connections.findByWorkspaceId(workspace.getId()).getFirst();
        ConnectionFixtures.removeAndKeepData(removed, Instant.now().plus(Duration.ofDays(7)));
        connections.saveAndFlush(removed);
        assertThat(preferencesOfTeam())
                .singleElement()
                .satisfies(entry -> assertThat(entry.removed()).isTrue());

        patch(false).expectStatus().isOk();

        assertThat(messageTimestamps()).containsExactly("other.1");
        patch(true).expectStatus().isNotFound();
        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, SLACK_USER))
                .isTrue();
    }

    @Test
    @WithMentorUser
    void shouldRefuseAllowingMessagesWhileSlackIsDisconnected() {
        patch(false).expectStatus().isOk();

        patch(true).expectStatus().isEqualTo(409);

        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, SLACK_USER))
                .isTrue();
    }

    @Test
    @WithMentorUser
    void shouldWithdrawTheConnectedAndTheDisconnectedSlackUserOfTheAccountWhenThePersonConnectedSlackAgain() {
        link("UNEW", account, null);

        assertThat(preferencesOfTeam())
                .singleElement()
                .satisfies(entry -> assertThat(entry.slackAccountConnected()).isTrue());
        patch(false).expectStatus().isOk();

        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, "UNEW"))
                .isTrue();
        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, SLACK_USER))
                .isTrue();
        assertThat(withdrawalsInTheJournal()).containsExactlyInAnyOrder("UNEW", SLACK_USER);
    }

    @Test
    @WithMentorUser
    void shouldShowMessageUseOnWhileOneDisconnectedSlackUserIsInUseAndTurnTheRestOff() {
        link("UNEWER", account, Instant.now());
        insertMessage("own.1", null, SLACK_USER);
        consentService.recordChannelMessageOptOut(workspace.getId(), team, List.of("UNEWER"), account, Instant.now());

        assertThat(preferencesOfTeam()).singleElement().satisfies(entry -> {
            assertThat(entry.slackAccountConnected()).isFalse();
            assertThat(entry.channelMessagesAllowed()).isTrue();
        });

        var answer = Objects.requireNonNull(patch(false)
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceSlackPreferencesDTO.class)
                .returnResult()
                .getResponseBody());

        assertThat(answer.channelMessagesAllowed()).isFalse();
        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, SLACK_USER))
                .isTrue();
        assertThat(messageTimestamps()).isEmpty();
        assertThat(preferencesOfTeam())
                .singleElement()
                .satisfies(entry -> assertThat(entry.channelMessagesAllowed()).isFalse());
    }

    @Test
    @WithMentorUser
    void shouldKeepWithdrawalWhenAnOldPageTriesToAllowMessagesAfterReauthorization() {
        link("UNEW", account, null);
        patch(false).expectStatus().isOk();
        String previous = Objects.requireNonNull(preferencesOfTeam().getFirst().bindingRevision());
        assertThat(jdbc.update("""
            UPDATE connection SET credentials_generation=credentials_generation+1
            WHERE workspace_id=? AND kind='SLACK' AND provider_team_id=?
            """, workspace.getId(), team)).isOne();
        patch(true, null).expectStatus().isEqualTo(409);
        patch(true, previous).expectStatus().isEqualTo(409);
        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, "UNEW"))
                .isTrue();
        patch(true).expectStatus().isOk();
        patch(false, previous).expectStatus().isOk();
        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, "UNEW"))
                .isTrue();
    }

    @Test
    @WithMentorUser
    void shouldAllowOnlyTheConnectedSlackUserAndKeepTheOptOutThatADisconnectedSlackUserMadeInSlack() {
        link("UNEW", account, null);
        consentService.recordChannelMessageOptOut(workspace.getId(), team, List.of(SLACK_USER), null, Instant.now());
        consentService.recordChannelMessageOptOut(workspace.getId(), team, List.of("UNEW"), account, Instant.now());

        assertThat(preferencesOfTeam()).singleElement().satisfies(entry -> {
            assertThat(entry.slackAccountConnected()).isTrue();
            assertThat(entry.channelMessagesAllowed()).isFalse();
        });

        var answer = Objects.requireNonNull(patch(true)
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceSlackPreferencesDTO.class)
                .returnResult()
                .getResponseBody());

        assertThat(answer.channelMessagesAllowed()).isTrue();
        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, "UNEW"))
                .isFalse();
        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, SLACK_USER))
                .isTrue();
    }

    @Test
    @WithMentorUser
    void shouldAnswerMessageUseOnWhenALaterChoiceInSlackKeepsOneSlackUserInUse() {
        link("UNEW", account, null);
        consentService.recordChannelMessageOptIn(
                workspace.getId(), team, "UNEW", Instant.now().plus(Duration.ofHours(1)));

        var answer = Objects.requireNonNull(patch(false)
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceSlackPreferencesDTO.class)
                .returnResult()
                .getResponseBody());

        assertThat(answer.channelMessagesAllowed()).isTrue();
        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, SLACK_USER))
                .isTrue();
        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, "UNEW"))
                .isFalse();
        assertThat(withdrawalsInTheJournal())
                .as("the fact names only the Slack user that this decision withdrew")
                .containsExactly(SLACK_USER);
        assertThat(preferencesOfTeam())
                .singleElement()
                .satisfies(entry -> assertThat(entry.channelMessagesAllowed()).isTrue());
    }

    @Test
    @WithMentorUser
    void shouldNotOfferTheSlackUserThatAnotherAccountNowHolds() {
        link(SLACK_USER, otherAccount, null);
        insertMessage("moved.1", otherAccount, SLACK_USER);

        assertThat(preferencesOfTeam()).isEmpty();
        patch(false).expectStatus().isNotFound();

        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, SLACK_USER))
                .isFalse();
        assertThat(messageTimestamps()).containsExactly("moved.1");
    }

    @Test
    @WithMentorUser
    void shouldNotOfferTheSlackUserThatAnotherAccountHoldsThroughANewerDisconnectedLink() {
        link(SLACK_USER, otherAccount, Instant.now());

        assertThat(preferencesOfTeam()).isEmpty();
        patch(false).expectStatus().isNotFound();

        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, SLACK_USER))
                .isFalse();
    }

    @Test
    @WithMentorUser
    void shouldTurnOffEveryDisconnectedSlackUserThatTheAccountHoldsInTheTeam() {
        link("UNEWER", account, Instant.now());
        insertMessage("newer.1", null, "UNEWER");
        insertMessage("own.1", null, SLACK_USER);
        insertMessage("other.1", otherAccount, "UOTHER");

        assertThat(preferencesOfTeam())
                .singleElement()
                .satisfies(entry -> assertThat(entry.slackAccountConnected()).isFalse());
        patch(false).expectStatus().isOk();

        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, "UNEWER"))
                .isTrue();
        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, SLACK_USER))
                .isTrue();
        assertThat(messageTimestamps()).containsExactly("other.1");
        // A restore replays the journal, one withdrawal per Slack user.
        assertThat(withdrawalsInTheJournal()).containsExactlyInAnyOrder("UNEWER", SLACK_USER);
    }

    @Test
    @WithMentorUser
    void shouldTurnOffFiveSlackUsersWithOnePrivacyFactSoTheAnswerReportsWhatItCommitted() {
        var others = List.of("UHELD1", "UHELD2", "UHELD3", "UHELD4");
        others.forEach(slackUserId -> link(slackUserId, account, Instant.now()));
        for (String slackUserId : others) insertMessage("held." + slackUserId, null, slackUserId);

        var answer = Objects.requireNonNull(patch(false)
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceSlackPreferencesDTO.class)
                .returnResult()
                .getResponseBody());

        assertThat(answer.channelMessagesAllowed()).isFalse();
        for (String slackUserId : List.of("UHELD1", "UHELD2", "UHELD3", "UHELD4", SLACK_USER)) {
            assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                            workspace.getId(), team, slackUserId))
                    .as(slackUserId)
                    .isTrue();
        }
        assertThat(messageTimestamps()).isEmpty();
        // An answer confirms only a few stored facts. One fact names every Slack user, so any number of them fits.
        assertThat(withdrawalFactsInTheJournal()).isOne();
        assertThat(withdrawalsInTheJournal())
                .containsExactlyInAnyOrder("UHELD1", "UHELD2", "UHELD3", "UHELD4", SLACK_USER);
    }

    @Test
    @WithMentorUser
    void shouldTurnOffAnOlderDisconnectedSlackUserThatTheAccountStillHoldsWhenAnotherAccountHoldsTheNewerOne() {
        link("UNEWER", account, Instant.now());
        link("UNEWER", otherAccount, Instant.now());

        assertThat(preferencesOfTeam())
                .singleElement()
                .satisfies(entry -> assertThat(entry.slackAccountConnected()).isFalse());
        patch(false).expectStatus().isOk();

        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, SLACK_USER))
                .isTrue();
        assertThat(consents.existsByWorkspaceIdAndSlackTeamIdAndSlackUserIdAndIngestionOptedOutTrue(
                        workspace.getId(), team, "UNEWER"))
                .isFalse();
    }

    /** The Slack users whose withdrawal in this workspace the privacy journal holds. */
    private List<@Nullable String> withdrawalsInTheJournal() {
        return jdbc.queryForList(
                "SELECT jsonb_array_elements_text(refs->'slackUserIds') FROM privacy_journal"
                        + " WHERE kind = 'SLACK_PARTICIPANT_WITHDRAWN' AND refs->>'workspaceId' = ?",
                String.class,
                Long.toString(workspace.getId()));
    }

    private @Nullable Integer withdrawalFactsInTheJournal() {
        return jdbc.queryForObject(
                "SELECT count(*) FROM privacy_journal"
                        + " WHERE kind = 'SLACK_PARTICIPANT_WITHDRAWN' AND refs->>'workspaceId' = ?",
                Integer.class,
                Long.toString(workspace.getId()));
    }

    /** A Slack link of {@code owner}; a disconnect leaves it on the account, disabled. */
    private void link(String slackUserId, long owner, @Nullable Instant disabledAt) {
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() ->
                        providers.saveAndFlush(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        var identity = new Identity();
        identity.setAccount(accountRepository.findById(owner).orElseThrow());
        identity.setProviderId(Objects.requireNonNull(provider.getId()));
        identity.setProviderTeamId(team);
        identity.setProviderUserKey(slackUserId);
        identity.setLinkedVia(Identity.LinkedVia.MANUAL);
        identity.setDisabledAt(disabledAt);
        identities.saveAndFlush(identity);
    }

    private WebTestClient.ResponseSpec patch(boolean allowed) {
        String revision = allowed
                ? preferencesOfTeam().stream()
                        .findFirst()
                        .map(WorkspaceSlackPreferencesDTO::bindingRevision)
                        .orElse(null)
                : null;
        return patch(allowed, revision);
    }

    private WebTestClient.ResponseSpec patch(boolean allowed, @Nullable String revision) {
        return http.patch()
                .uri("/workspaces/{slug}/slack/me/preferences", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .bodyValue(
                        revision == null
                                ? Map.of("channelMessagesAllowed", allowed)
                                : Map.of("channelMessagesAllowed", allowed, "bindingRevision", revision))
                .exchange();
    }

    private List<WorkspaceSlackPreferencesDTO> preferencesOfTeam() {
        var all = Objects.requireNonNull(http.get()
                .uri("/user/slack/preferences")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(SlackUserPreferencesDTO.class)
                .returnResult()
                .getResponseBody());
        return all.workspaces().stream()
                .filter(entry -> entry.slackTeamId().equals(team))
                .toList();
    }

    private SlackThreadTestSupport.BoundConversation bind(Practice practice, long thread, long about) {
        return SlackThreadTestSupport.seedBoundConversation(
                reviews,
                assignments,
                reviewItems,
                items,
                results,
                feedbacks,
                bases,
                workspace.getId(),
                practice,
                thread,
                about);
    }

    private void insertMessage(String slackTs, @Nullable Long authorAccountId, String authorSlackUserId) {
        jdbc.update(
                "INSERT INTO slack_message (workspace_id, slack_team_id, slack_channel_id, slack_ts,"
                        + " author_slack_user_id, author_account_id, ingested_at) VALUES (?, ?, ?, ?, ?, ?, now())",
                workspace.getId(),
                team,
                CHANNEL,
                slackTs,
                authorSlackUserId,
                authorAccountId);
    }

    private List<@Nullable String> messageTimestamps() {
        return jdbc.queryForList(
                "SELECT slack_ts FROM slack_message WHERE workspace_id = ? ORDER BY slack_ts",
                String.class,
                workspace.getId());
    }

    private long insertThread(long... members) {
        StringBuilder ids = new StringBuilder("{");
        for (int i = 0; i < members.length; i++) {
            if (i > 0) ids.append(',');
            ids.append(members[i]);
        }
        ids.append('}');
        return Objects.requireNonNull(jdbc.queryForObject(
                "INSERT INTO slack_thread (workspace_id, slack_team_id, slack_channel_id, slack_thread_ts, first_ts,"
                        + " last_ts, message_count, participant_account_ids, created_at) VALUES (?, ?, ?, 'root.1',"
                        + " '1700000000.000000', '1700000000.000000', 1, ?::bigint[], now()) RETURNING id",
                Long.class,
                workspace.getId(),
                team,
                CHANNEL,
                ids.toString()));
    }

    private List<Long> participants(long thread) {
        Long[] ids = jdbc.queryForObject(
                "SELECT participant_account_ids FROM slack_thread WHERE id = ?",
                (rs, n) -> (Long[]) rs.getArray(1).getArray(),
                thread);
        return List.of(Objects.requireNonNull(ids));
    }
}
