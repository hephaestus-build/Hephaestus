package de.tum.cit.aet.hephaestus.mentoring.integrations.slack.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.privacy.IdentityRestriction;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAiChoices;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.ai.spi.ModelKind;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.integrations.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.capture.ThreadCaptureSource;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.channel.SlackChannelConsentService;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessage;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMessageRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannel.ConsentState;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackMonitoredChannelRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackParticipantConsentRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThread;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.domain.SlackThreadRows;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.events.SlackChannelErasure;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.retention.SlackRetentionPurger;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinition;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.review.ItemEventState;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewDue;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewStarts;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewedItemListener;
import de.tum.cit.aet.hephaestus.reviews.review.model.Review;
import de.tum.cit.aet.hephaestus.reviews.spi.BoundModelSlot;
import de.tum.cit.aet.hephaestus.reviews.spi.FrozenModel;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewCompleted;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewModelBindings;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewVersionKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions.Tx;
import de.tum.cit.aet.hephaestus.testconfig.OccasionHistory;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemEventRecorded;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventRepository;
import de.tum.cit.aet.hephaestus.work.spi.FoundBy;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemEventInput;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.work.spi.SourceReadAudience;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewAudience;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.AopTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

@Transactional
@TestPropertySource(properties = "hephaestus.integration.slack.enabled=true")
class ThreadItemSourceIntegrationTest extends BaseIntegrationTest {
    @BeforeEach
    void startReviews(@Autowired ReviewStarts reviewStarts) {
        when(reviewStarts.enabled()).thenReturn(true);
    }

    @Autowired
    private ThreadItemSource source;

    @Autowired
    private PersonDataCopyRecorder recorder;

    @Autowired
    private PersonAiChoices choices;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @PersistenceContext
    private @Nullable EntityManager entities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private SlackThreadRepository threads;

    @Autowired
    private SlackMessageRepository messages;

    @Autowired
    private SlackMonitoredChannelRepository channels;

    @Autowired
    private SlackParticipantConsentRepository consent;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private PlatformTransactionManager transactions;

    @Test
    void shouldKeepTheTransactionUsableWhenThePinnedSourceChanged() {
        var fixture = fixture();
        var pinned = source.pin(fixture.item(), null);
        var thread = threads.findById(Objects.requireNonNull(fixture.item().sourceId()))
                .orElseThrow();
        thread.setLastTs("1730000001.000001");
        threads.saveAndFlush(thread);

        var rollbackOnly = new TransactionTemplate(transactions).execute(status -> {
            assertThatThrownBy(() -> source.capture(pinned, request())).isInstanceOf(ItemCaptureException.class);
            return status.isRollbackOnly();
        });

        assertThat(rollbackOnly).isFalse();
        Objects.requireNonNull(entities).clear();
        assertThat(threads.findById(Objects.requireNonNull(fixture.item().sourceId()))
                        .orElseThrow()
                        .getLastTs())
                .isEqualTo("1730000001.000001");
    }

    @Autowired
    private ThreadReferences references;

    @Autowired
    private SlackThreadRows rows;

    private @Nullable String details(long ws, long connection, String team, String ts) {
        return rows.messages(ws, connection, team, new SlackThreadRows.Part("C1", ts, "9999999999.000000", 50)).stream()
                .filter(message -> message.getStamp().equals(ts))
                .findFirst()
                .orElseThrow()
                .getDetails();
    }

    @Test
    void shouldKeepDetailsOutOfThePinAndRejectObservationsThatPredateFileWithdrawal() {
        var fixture = fixture();
        var item = fixture.item();
        var ws = item.workspaceId();
        var team = fixture.teamId();
        var epoch = UUID.randomUUID();
        var channel = channels.findByWorkspaceIdAndSlackChannelId(ws, "C1").orElseThrow();
        channel.setConsentAnnouncementId(epoch);
        channel.setIngestAfter(Instant.EPOCH);
        channels.saveAndFlush(channel);
        var pin = source.pin(item, null);
        var details = """
            {"reactions":{"eyes":3},"files":{"F1":{"type":"pdf","bytes":42}}}
            """;
        var connection = Objects.requireNonNull(item.connectionId());
        String ts = "1700000000.000000";
        var monitor = new SlackMessageRepository.DetailsMonitor(team, "C1", connection, epoch, Instant.EPOCH, 0);
        var message = new SlackMessageRepository.ObservedMessage(ts, "U1", "First turn", null);
        assertThat(messages.replaceDetails(ws, monitor, message, details)).isOne();
        assertThat(details(ws, connection, team, ts)).isNotNull();
        assertThat(source.pin(item, null).version()).isEqualTo(pin.version());
        assertThat(channels.invalidateDetails(ws, team, null)).isOne();
        assertThat(messages.clearFile(ws, team, "F1")).isOne();
        assertThat(messages.replaceDetails(ws, monitor, message, details)).isZero();
        assertThat(details(ws, connection, team, ts)).isNull();
        assertThat(messages.replaceDetails(
                        ws,
                        new SlackMessageRepository.DetailsMonitor(team, "C1", connection, epoch, Instant.EPOCH, 1),
                        message,
                        details))
                .isOne();
        assertThat(messages.applyEdit(ws, team, "C1", ts, "revised", Instant.now()))
                .isOne();
        assertThat(details(ws, connection, team, ts)).isNull();
    }

    @Test
    void shouldNameOnlyAParticipantsReadableThreadAndWithholdTheChannel() {
        var fixture = fixture();
        var item = fixture.item();
        var reader = fixture.secondAccountId();
        var page = List.of(item);
        var allowed = references.references(item.workspaceId(), reader, page);
        var thread = (ProviderReference.Visible) Objects.requireNonNull(allowed.get(item.itemId()));
        assertThat(thread.noun().one()).isEqualTo("thread");
        assertThat(thread.place()).isEqualTo(ProviderReference.UNAVAILABLE);
        assertThat(references.references(item.workspaceId(), Long.MAX_VALUE, page))
                .isEmpty();
        consent.decide(item.workspaceId(), fixture.teamId(), "U2", true, Instant.now());
        assertThat(references.references(item.workspaceId(), reader, page)).isEmpty();
    }

    @Test
    void shouldReadTheOriginalImportAndRejectAReplacementSource() {
        var fixture = fixture();
        var original = fixture.item();
        var other = new ItemRef(
                original.workspaceId(),
                original.itemId(),
                ThreadEvents.THREAD,
                original.sourceId(),
                null,
                Long.MAX_VALUE,
                "SLACK");
        var detached = new ItemRef(
                original.workspaceId(),
                original.itemId(),
                ThreadEvents.THREAD,
                original.sourceId(),
                null,
                null,
                "SLACK");
        assertThat(source.permits(original, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
        assertThat(source.permits(other, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        assertThat(source.permits(detached, SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        assertThat(references.references(original.workspaceId(), fixture.secondAccountId(), List.of(other)))
                .isEmpty();
    }

    @Test
    void shouldCaptureOnlyThePinnedTenantAndKeepEveryHumanTurn() {
        var fixture = fixture();
        assertThat(source.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
        var pinned = source.pin(fixture.item(), null);
        var capture = source.capture(pinned, request());
        assertThat(new String(
                        Objects.requireNonNull(capture.files().get(ThreadCaptureSource.OUTPUT_KEY)),
                        StandardCharsets.UTF_8))
                .contains("First turn", "Second turn");
        assertThat(pinned.roles()).hasSize(2);
        long foreignWorkspace = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("thread-foreign-" + UUID.randomUUID()))
                .getId();
        assertUnavailable(
                new ItemRef(
                        foreignWorkspace,
                        fixture.item().itemId(),
                        ThreadEvents.THREAD,
                        fixture.item().sourceId(),
                        null),
                ItemCaptureCode.ITEM_NOT_VISIBLE);
    }

    @Test
    void shouldWithholdTheWholeThreadWhenAContextParticipantOptsOutAfterPinning() {
        var fixture = fixture();
        assertThat(source.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
        var pinned = source.pin(fixture.item(), null);
        consent.decide(fixture.item().workspaceId(), fixture.teamId(), "U2", true, Instant.now());
        assertThat(source.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        var captured = source.capture(pinned, request());
        assertThat(captured.files()).isEmpty();
        assertThat(captured.completeness()).isEmpty();
        assertThat(captured.stateOverrides())
                .containsEntry(
                        ThreadCaptureSource.SOURCE,
                        new SourceCaptureState.Redacted(SourceAbsenceReason.CONSENT_NOT_ACTIVE));
    }

    @Test
    void shouldLeaveOutOnlyTheTurnOfAnAuthorWhoChoseNoAi() {
        var fixture = fixture();
        var before = source.pin(fixture.item(), null);
        chooseNoAi(fixture.secondAccountId());

        assertThat(source.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isTrue();
        // The version that a review pinned before the choice holds the words, so no capture reads it any more.
        assertThatThrownBy(() -> source.capture(before, request()))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.VERSION_UNAVAILABLE));
        var pinned = source.pin(fixture.item(), null);
        assertThat(pinned.roles())
                .as("the author who refuses is not reviewed")
                .singleElement()
                .satisfies(role -> assertThat(role.identity().subject()).isEqualTo("U1"));
        var capture = source.capture(pinned, request());
        for (var file : capture.files().values())
            assertThat(new String(file, StandardCharsets.UTF_8)).doesNotContain("Second turn", "U2", "1700000001");
        assertThat(new String(
                        Objects.requireNonNull(capture.files().get(ThreadCaptureSource.OUTPUT_KEY)),
                        StandardCharsets.UTF_8))
                .contains("First turn", LeftOutWords.MARKER);
        assertThat(capture.captureLimitations())
                .containsEntry(ThreadCaptureSource.SOURCE, List.of(LeftOutWords.LIMITATION));
    }

    private enum WriterCase {
        NO_ACCOUNT(2),
        NO_CHOICE(2),
        ANOTHER_CHOICE(2),
        NO_AI(1),
        NO_AI_BEHIND_A_DISABLED_LINK(1),
        NO_AI_IN_ANOTHER_TEAM(2),
        JOINED_AN_ACCOUNT_WITH_AN_OLDER_NO_AI(1),
        BLOCKED(2),
        BLOCKED_WITH_NO_AI(1),
        ERASED(0),
        ACCOUNT_BEING_DELETED(0);

        /** Of the two writers, how many a new capture keeps. The second one is the first to go. */
        private final int writersKept;

        WriterCase(int writersKept) {
            this.writersKept = writersKept;
        }
    }

    /**
     * The check before a call refuses the second writer exactly when a new capture does not hold their words.
     */
    @ParameterizedTest
    @EnumSource(WriterCase.class)
    void shouldCaptureAThreadAgainWithOnlyTheWritersThatTheCheckBeforeACallPermits(WriterCase given) {
        var fixture = fixture();
        var before = writersOfACapture(fixture.item());
        assertThat(before).extracting(PersonCopyIdentity::subject).containsExactlyInAnyOrder("U1", "U2");
        assertThat(choices.anyRefusesAi(before)).isFalse();

        arrange(given, fixture);

        var again = writersOfACapture(fixture.item());
        assertThat(again)
                .extracting(PersonCopyIdentity::subject)
                .containsExactlyInAnyOrderElementsOf(List.of("U1", "U2").subList(0, given.writersKept));
        assertThat(choices.anyRefusesAi(before)).isEqualTo(given.writersKept < 2);
        assertThat(choices.anyRefusesAi(again)).isFalse();
    }

    private void arrange(WriterCase given, Fixture fixture) {
        long writer = fixture.secondAccountId();
        Objects.requireNonNull(entities).flush();
        switch (given) {
            case NO_CHOICE -> {}
            case NO_ACCOUNT -> jdbc.update("DELETE FROM identity WHERE account_id=?", writer);
            case ANOTHER_CHOICE -> choose(writer, AiChoice.CLOUD);
            case NO_AI -> choose(writer, AiChoice.NO_AI);
            case NO_AI_BEHIND_A_DISABLED_LINK -> {
                choose(writer, AiChoice.NO_AI);
                jdbc.update("UPDATE identity SET disabled_at=now() WHERE account_id=?", writer);
            }
            case NO_AI_IN_ANOTHER_TEAM -> {
                var workspace =
                        workspaces.findById(fixture.item().workspaceId()).orElseThrow();
                choose(human(workspace, fixture.providerId(), "other-" + fixture.teamId(), "U2"), AiChoice.NO_AI);
            }
            case JOINED_AN_ACCOUNT_WITH_AN_OLDER_NO_AI -> {
                var older = accounts.saveAndFlush(new Account("Older"));
                choose(Objects.requireNonNull(older.getId()), AiChoice.NO_AI);
                jdbc.update("UPDATE identity SET account_id=? WHERE account_id=?", older.getId(), writer);
            }
            case BLOCKED -> status(writer, Account.Status.BLOCKED);
            case BLOCKED_WITH_NO_AI -> {
                choose(writer, AiChoice.NO_AI);
                status(writer, Account.Status.BLOCKED);
            }
            case ERASED -> restrict(fixture);
            // A deletion restricts each identity of the account in the transaction that ends the account.
            case ACCOUNT_BEING_DELETED -> {
                restrict(fixture);
                status(writer, Account.Status.DELETING);
            }
        }
        Objects.requireNonNull(entities).clear();
    }

    private void choose(long accountId, AiChoice choice) {
        jdbc.update("UPDATE account SET ai_choice=?,ai_choice_at=now() WHERE id=?", choice.name(), accountId);
    }

    private void status(long accountId, Account.Status status) {
        jdbc.update("UPDATE account SET status=? WHERE id=?", status.name(), accountId);
    }

    private void restrict(Fixture fixture) {
        var erased = new IdentityRestriction();
        erased.setProviderId(fixture.providerId());
        erased.setProviderUserKey("U2");
        erased.setProviderTeamId(fixture.teamId());
        erased.setKind(IdentityRestriction.Kind.ERASED);
        var entityManager = Objects.requireNonNull(entities);
        entityManager.persist(erased);
        entityManager.flush();
    }

    /** An expected difference: an opt-out is about the ingest of Slack messages, and it is no choice about AI. */
    @Test
    void shouldCloseTheThreadForAnOptOutThatTheCheckBeforeACallDoesNotCount() {
        var fixture = fixture();
        var before = writersOfACapture(fixture.item());

        consent.decide(fixture.item().workspaceId(), fixture.teamId(), "U2", true, Instant.now());

        assertThat(writersOfACapture(fixture.item())).isEmpty();
        assertThat(choices.anyRefusesAi(before)).isFalse();
    }

    /** Whose words a new capture copies: nobody's when the thread is withheld. */
    private List<PersonCopyIdentity> writersOfACapture(ItemRef item) {
        try (var copied = recorder.begin()) {
            try {
                source.capture(source.pin(item, null), request());
            } catch (ItemCaptureException withheld) {
                assertThat(withheld.code()).isEqualTo(ItemCaptureCode.CONSENT_WITHHELD);
            }
            return copied.writers();
        }
    }

    @Test
    void shouldWithholdAThreadWhoseAuthorsAllChoseNoAi() {
        var fixture = fixture();
        jdbc.update(
                "UPDATE account SET ai_choice='NO_AI', ai_choice_at=now() WHERE id IN (SELECT author_account_id FROM"
                        + " slack_message WHERE workspace_id=?)",
                fixture.item().workspaceId());

        assertThat(source.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        assertUnavailable(fixture.item(), ItemCaptureCode.CONSENT_WITHHELD);
    }

    private void chooseNoAi(long accountId) {
        var account = accounts.findById(accountId).orElseThrow();
        account.setAiChoice(AiChoice.NO_AI);
        account.setAiChoiceAt(Instant.now());
        accounts.saveAndFlush(account);
    }

    @Test
    void shouldCountAHumanStandingOverANoAiAuthorUntilAVisibilityControlHidesTheThread() {
        var fixture = fixture();
        var human = SourceReadAudience.HUMAN_RECORDED_STANDING;
        chooseNoAi(fixture.secondAccountId());

        assertThat(source.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, human))
                .isTrue();

        consent.decide(fixture.item().workspaceId(), fixture.teamId(), "U2", true, Instant.now());
        assertThat(source.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY))
                .isFalse();
        assertUnavailable(fixture.item(), ItemCaptureCode.CONSENT_WITHHELD);
        assertThat(source.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, human))
                .isFalse();
    }

    @Test
    void shouldRefuseTheHumanStandingWhenANoAiAuthorHasAPermanentErasureFence() {
        var fixture = fixture();
        var author = accounts.findById(fixture.secondAccountId()).orElseThrow();
        author.setAiChoice(AiChoice.NO_AI);
        author.setAiChoiceAt(Instant.now());
        accounts.saveAndFlush(author);
        var human = SourceReadAudience.HUMAN_RECORDED_STANDING;
        assertThat(source.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, human))
                .isTrue();

        var erased = new IdentityRestriction();
        erased.setProviderId(fixture.providerId());
        erased.setProviderUserKey("U2");
        erased.setProviderTeamId(fixture.teamId());
        erased.setKind(IdentityRestriction.Kind.ERASED);
        var entityManager = Objects.requireNonNull(entities);
        entityManager.persist(erased);
        entityManager.flush();

        assertThat(source.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, human))
                .isFalse();
    }

    @Test
    void shouldRefuseANewReviewAndTheHumanStandingWhenTheChannelConsentIsNoLongerActive() {
        var fixture = fixture();
        var human = SourceReadAudience.HUMAN_RECORDED_STANDING;
        assertThat(source.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, human))
                .isTrue();
        assertThat(source.permits(fixture.item(), SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isTrue();
        jdbc.update(
                "UPDATE slack_monitored_channel SET consent_state='PAUSED' WHERE workspace_id=? AND"
                        + " slack_channel_id='C1'",
                fixture.item().workspaceId());
        assertThat(source.permits(fixture.item(), SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY, human))
                .isFalse();
        assertThat(source.permits(fixture.item(), SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .isFalse();
    }

    @Test
    void anotherActiveSlackTeamCannotReplaceTheThreadSourceConnection() {
        var fixture = fixture();
        var pinned = source.pin(fixture.item(), null);
        var workspace = workspaces.findById(fixture.item().workspaceId()).orElseThrow();
        var original = connections
                .findById(Objects.requireNonNull(pinned.integration()).connectionId())
                .orElseThrow();
        ConnectionFixtures.reachState(original, ConnectionState.DISCONNECTED);
        connections.saveAndFlush(original);
        String otherTeam = "other-" + UUID.randomUUID();
        var other = new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig(otherTeam, null, null));
        ConnectionFixtures.reachState(other, ConnectionState.ACTIVE);
        connections.saveAndFlush(other);

        assertThat(source.permits(fixture.item(), SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .isFalse();
        assertUnavailable(fixture.item(), ItemCaptureCode.ITEM_NOT_VISIBLE);
        assertThat(source.capture(pinned, request()).files()).doesNotContainKey(ThreadCaptureSource.OUTPUT_KEY);
    }

    @Autowired
    private SlackThreadEventScheduler scheduler;

    @Autowired
    private ReviewedItemListener reviewedItems;

    @Autowired
    private ReviewRepository reviews;

    @Autowired
    private JdbcTemplate jdbc;

    @MockitoBean
    private ReviewModelBindings models;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldAdvanceOnlyTheCompletedThreadVersionAndNeverRewind(boolean newerTurn) {
        var fixture = fixture();
        var pinned = source.pin(fixture.item(), null);
        long workspaceId = fixture.item().workspaceId();
        long threadId = Objects.requireNonNull(fixture.item().sourceId());
        Instant at = Instant.now();
        var review = reviews.saveAndFlush(Review.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .itemId(fixture.item().itemId())
                .itemKind(fixture.item().kind().value())
                .kind(ReviewKind.ITEM)
                .itemVersion(pinned.version().value())
                .origin(ReviewOrigin.EVENT)
                .versionKind(ReviewVersionKind.ITEM_REVISION)
                .audience(ReviewAudience.PERSONAL)
                .status(ReviewStatus.COMPLETE)
                .orderedAt(at)
                .createdAt(at)
                .admittedAt(at)
                .completedAt(at)
                .build());
        if (newerTurn) {
            jdbc.update(
                    "UPDATE slack_thread SET last_ts='1700000002.000000', message_count=3 WHERE workspace_id=? AND"
                            + " id=?",
                    workspaceId,
                    threadId);
        }
        ReviewedItemListener listener = AopTestUtils.getUltimateTargetObject(reviewedItems);
        listener.onReviewCompleted(new ReviewCompleted(review.getId(), workspaceId));
        String watermark = jdbc.queryForObject(
                "SELECT last_reviewed_ts FROM slack_thread WHERE workspace_id=? AND id=?",
                String.class,
                workspaceId,
                threadId);
        if (newerTurn) assertThat(watermark).isNull();
        else {
            assertThat(watermark).isEqualTo("1700000001.000000");
            assertThat(threads.advanceReviewWatermark(workspaceId, threadId, "1700000000.000000"))
                    .isZero();
            assertThat(jdbc.queryForObject(
                            "SELECT last_reviewed_ts FROM slack_thread WHERE workspace_id=? AND id=?",
                            String.class,
                            workspaceId,
                            threadId))
                    .isEqualTo("1700000001.000000");
        }
    }

    @Nested
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    class SettledOccasions {
        @Autowired
        private Clock clock;

        @Autowired
        private ItemEventRepository occasions;

        @Autowired
        private SlackChannelConsentService channelConsent;

        @Autowired
        private PracticeVersionService practices;

        @Autowired
        private ReviewDue driver;

        @ParameterizedTest
        @ValueSource(booleans = {false, true})
        void shouldReviewTheResumedThreadAtTheGapVersionInOneSweep(boolean retryFirst) {
            var recording = Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
                var item = reviewableThread(fixture(true).item());
                assertThat(source.capture(source.pin(item, null), request()).completeness())
                        .containsEntry(ThreadCaptureSource.SOURCE, SourceCompleteness.COMPLETE);
                return recordAndPause(item);
            }));
            var item = recording.item();
            var held = occasion(item, recording.eventId());
            assertThat(held.getReason()).isEqualTo(ReviewRequestReason.CONSENT_WITHHELD);
            assertNoReviewOrResult(recording);

            channelConsent.transition(item.workspaceId(), "C1", ConsentState.ACTIVE, null);
            var resumed = source.pin(item, null);
            assertThat(resumed.version().value()).isNotEqualTo(held.getItemVersion());
            assertThat(source.capture(resumed, request()).completeness())
                    .containsEntry(ThreadCaptureSource.SOURCE, SourceCompleteness.PARTIAL);
            if (retryFirst) offer(recording);

            scheduler.sweepNow();

            assertThat(jdbc.queryForList(
                            "SELECT item_version FROM review WHERE workspace_id=? AND item_id=?",
                            String.class,
                            item.workspaceId(),
                            item.itemId()))
                    .containsExactly(resumed.version().value());
            var original = occasion(item, recording.eventId());
            assertThat(original.getState()).isEqualTo(ItemEventState.WITHHELD);
            assertThat(original.getReason())
                    .isEqualTo(
                            retryFirst
                                    ? ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE
                                    : ReviewRequestReason.COALESCED);
        }

        @Test
        void shouldWithholdTheOriginalVersionWhenResumeAddsAHistoryGap() {
            var recording = recordBeforePause();
            var item = recording.item();
            var held = occasion(item, recording.eventId());
            assertThat(held.getReason()).isEqualTo(ReviewRequestReason.CONSENT_WITHHELD);

            channelConsent.transition(item.workspaceId(), "C1", ConsentState.ACTIVE, null);
            assertThat(source.pin(item, null).version().value()).isNotEqualTo(held.getItemVersion());
            offer(recording);

            var withheld = occasion(item, recording.eventId());
            assertThat(withheld.getState()).isEqualTo(ItemEventState.WITHHELD);
            assertThat(withheld.getReason()).isEqualTo(ReviewRequestReason.OCCASION_EVIDENCE_UNAVAILABLE);
            assertNoReviewOrResult(recording);
        }

        @Test
        void shouldStartTheOnlyConsentHeldOccasionWhenTheChannelResumes() {
            var recording = Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
                var item = reviewableThread();
                // An earlier pause already marked the thread incomplete. Resuming again preserves this version.
                channelConsent.transition(item.workspaceId(), "C1", ConsentState.PAUSED, null);
                channelConsent.transition(item.workspaceId(), "C1", ConsentState.ACTIVE, null);
                return recordAndPause(item);
            }));
            var item = recording.item();
            var held = occasion(item, recording.eventId());
            assertThat(held.getState()).isEqualTo(ItemEventState.WAITING);
            assertThat(held.getReason()).isEqualTo(ReviewRequestReason.CONSENT_WITHHELD);
            assertThat(held.getRetryAt()).isAfter(clock.instant());
            assertNoReviewOrResult(recording);
            assertThat(incompletePublication(recording)).isEmpty();

            channelConsent.transition(item.workspaceId(), "C1", ConsentState.ACTIVE, null);
            assertThat(source.pin(item, null).version().value()).isEqualTo(held.getItemVersion());
            offer(recording);

            var started = occasion(item, recording.eventId());
            assertThat(started.getState()).isEqualTo(ItemEventState.STARTED);
            assertThat(started.getReason()).isNull();
            assertThat(reviews.findByWorkspaceIdAndEventId(item.workspaceId(), recording.eventId()))
                    .hasValueSatisfying(review -> {
                        assertThat(review.getItemId()).isEqualTo(item.itemId());
                        assertThat(review.getItemVersion()).isEqualTo(held.getItemVersion());
                        assertThat(review.getStatus()).isEqualTo(ReviewStatus.QUEUED);
                    });
        }

        @Test
        void shouldCoalesceTheOlderConsentHeldOccasionIntoTheNewerReviewWhenTheChannelResumes() {
            var older = recordBeforePause();
            var item = older.item();
            var held = occasion(item, older.eventId());
            assertThat(held.getReason()).isEqualTo(ReviewRequestReason.CONSENT_WITHHELD);
            var newer = Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
                channelConsent.transition(item.workspaceId(), "C1", ConsentState.ACTIVE, null);
                jdbc.update(
                        "UPDATE slack_message SET text='A revised second turn'"
                                + " WHERE workspace_id=? AND slack_channel_id='C1' AND slack_ts='1700000001.000000'",
                        item.workspaceId());
                var recorded = record(item, held.getOccurredAt().plusSeconds(1));
                channelConsent.transition(item.workspaceId(), "C1", ConsentState.PAUSED, null);
                return recorded;
            }));

            var stillHeld = occasion(item, older.eventId());
            assertThat(stillHeld.getState()).isEqualTo(ItemEventState.WAITING);
            assertThat(stillHeld.getReason()).isEqualTo(ReviewRequestReason.CONSENT_WITHHELD);
            assertThat(stillHeld.getDecidedAt()).isEqualTo(held.getDecidedAt());
            assertThat(stillHeld.getRetryAt()).isEqualTo(held.getRetryAt());
            var latest = occasion(item, newer.eventId());
            assertThat(latest.getState()).isEqualTo(ItemEventState.WAITING);
            assertThat(latest.getReason()).isEqualTo(ReviewRequestReason.CONSENT_WITHHELD);
            assertNoReviewOrResult(newer);

            channelConsent.transition(item.workspaceId(), "C1", ConsentState.ACTIVE, null);
            offer(older);
            offer(newer);

            var coalesced = occasion(item, older.eventId());
            assertThat(coalesced.getState()).isEqualTo(ItemEventState.WITHHELD);
            assertThat(coalesced.getReason()).isEqualTo(ReviewRequestReason.COALESCED);
            assertThat(occasion(item, newer.eventId()).getState()).isEqualTo(ItemEventState.STARTED);
            assertThat(jdbc.queryForList(
                            "SELECT event_id FROM review WHERE workspace_id=? AND item_id=?",
                            UUID.class,
                            item.workspaceId(),
                            item.itemId()))
                    .containsExactly(newer.eventId());
        }

        @Test
        void shouldRetryASettledOccasionWhenSlackHasYetToStoreItsWordsAgain() {
            var recording = Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
                var item = reviewableThread();
                var recorded = record(item, clock.instant());
                jdbc.update(
                        "UPDATE slack_message SET text=NULL WHERE workspace_id=? AND slack_channel_id='C1'"
                                + " AND slack_ts='1700000001.000000'",
                        item.workspaceId());
                return recorded;
            }));

            var waiting = occasion(recording.item(), recording.eventId());
            assertThat(waiting.getState()).isEqualTo(ItemEventState.RECORDED);
            assertThat(waiting.getReason()).isNull();
            assertNoReviewOrResult(recording);
            assertThat(incompletePublication(recording)).isEmpty();
            assertThat(PostgreSQLTestContainer.ownerJdbc()
                            .queryForList(
                                    "SELECT event_id FROM review_occasion WHERE workspace_id=? AND event_id=?"
                                            + " AND waiting_since IS NOT NULL AND retry_at IS NOT NULL",
                                    UUID.class,
                                    recording.item().workspaceId(),
                                    recording.eventId()))
                    .containsExactly(recording.eventId());

            jdbc.update(
                    "UPDATE slack_message SET text='Second turn' WHERE workspace_id=? AND"
                            + " slack_channel_id='C1' AND slack_ts='1700000001.000000'",
                    recording.item().workspaceId());
            offer(recording);

            assertThat(occasion(recording.item(), recording.eventId()).getState())
                    .isEqualTo(ItemEventState.STARTED);
            assertThat(reviews.findByWorkspaceIdAndEventId(recording.item().workspaceId(), recording.eventId()))
                    .isPresent();
        }

        @Test
        void shouldReviewTheSameOccasionOnceSlackAcceptsTheRefusedTokenAgain() {
            var recording = Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
                var item = reviewableThread();
                var recorded = record(item, clock.instant());
                changeConnection(
                        item,
                        connection -> ConnectionFixtures.report(
                                connection, ConnectionProblemType.CREDENTIAL_REFUSED, clock.instant()));
                return recorded;
            }));

            var waiting = occasion(recording.item(), recording.eventId());
            assertThat(waiting.getState()).isEqualTo(ItemEventState.RECORDED);
            assertThat(waiting.getReason()).isNull();
            assertNoReviewOrResult(recording);

            changeConnection(
                    recording.item(),
                    connection -> ConnectionFixtures.endProblem(connection, ConnectionProblemType.CREDENTIAL_REFUSED));
            offer(recording);

            assertThat(occasion(recording.item(), recording.eventId()).getState())
                    .isEqualTo(ItemEventState.STARTED);
            assertThat(reviews.findByWorkspaceIdAndEventId(recording.item().workspaceId(), recording.eventId()))
                    .isPresent();
        }

        private void changeConnection(ItemRef item, Consumer<Connection> change) {
            var connection = connections
                    .findActive(item.workspaceId(), IntegrationKind.SLACK)
                    .orElseThrow();
            change.accept(connection);
            connections.saveAndFlush(connection);
        }

        @Test
        void shouldWithholdASettledOccasionWhenSlackReportsTheThreadRemoved() {
            var recording = Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
                var item = reviewableThread();
                var recorded = record(item, clock.instant());
                jdbc.update(
                        "UPDATE slack_message SET deleted_at=now(), text=NULL"
                                + " WHERE workspace_id=? AND slack_channel_id='C1'",
                        item.workspaceId());
                return recorded;
            }));

            var withheld = occasion(recording.item(), recording.eventId());
            assertThat(withheld.getState()).isEqualTo(ItemEventState.WITHHELD);
            assertThat(withheld.getReason()).isEqualTo(ReviewRequestReason.ITEM_GONE);
            assertNoReviewOrResult(recording);
            assertThat(incompletePublication(recording)).isEmpty();
        }

        private ItemRef reviewableThread() {
            return reviewableThread(fixture().item());
        }

        private ItemRef reviewableThread(ItemRef item) {
            var workspace = workspaces.findById(item.workspaceId()).orElseThrow();
            workspace.getFeatures().setPracticesEnabled(true);
            workspaces.saveAndFlush(workspace);
            var definition = DefinitionTestFixtures.definition(
                    ThreadEvents.THREAD, "State the decision", "State the decision from the discussion.", null);
            // A practice about the discussion needs no single author from its two participants.
            practices.create(new PracticeVersionService.NewPractice(
                    item.workspaceId(),
                    "state-the-decision",
                    item.kind(),
                    new PracticeDefinition(
                            definition.name(),
                            definition.reviewOn(),
                            definition.appliesWhen(),
                            null,
                            definition.reads(),
                            definition.reviewedBy(),
                            definition.criteria(),
                            definition.script(),
                            definition.lineNotes(),
                            definition.guidance()),
                    null,
                    0,
                    null));
            when(models.models(eq(item.workspaceId()), anyList()))
                    .thenReturn(List.of(new BoundModelSlot(
                            "review",
                            ModelKind.CHAT,
                            new FrozenModel("instance:1", "OPENAI_COMPLETIONS", "test-model", null, Map.of()))));
            return item;
        }

        private Recording recordBeforePause() {
            return Objects.requireNonNull(
                    new TransactionTemplate(transactions).execute(status -> recordAndPause(reviewableThread())));
        }

        private Recording recordAndPause(ItemRef item) {
            var recorded = record(item, clock.instant());
            channelConsent.transition(item.workspaceId(), "C1", ConsentState.PAUSED, null);
            return recorded;
        }

        private Recording record(ItemRef item, Instant at) {
            var version = source.pin(item, null).version().value();
            return new Recording(
                    item,
                    items.record(new ItemEventInput(
                            item.workspaceId(),
                            item.itemId(),
                            ThreadEvents.SETTLED,
                            version,
                            at,
                            FoundBy.SYNC,
                            null,
                            null)));
        }

        private OccasionHistory occasion(ItemRef item, UUID eventId) {
            return occasions
                    .findByIdAndWorkspaceId(eventId, item.workspaceId())
                    .map(OccasionHistory::of)
                    .orElseThrow();
        }

        private void offer(Recording recording) {
            var item = recording.item();
            PostgreSQLTestContainer.ownerJdbc()
                    .update(
                            "UPDATE review_occasion SET retry_at=? WHERE id=? AND retry_at IS NOT NULL",
                            Timestamp.from(clock.instant().minusSeconds(1)),
                            recording.eventId());
            driver.run(item.workspaceId(), item.itemId(), recording.eventId(), clock.instant(), true, Instant.EPOCH);
        }

        private List<@Nullable UUID> incompletePublication(Recording recording) {
            return jdbc.queryForList(
                    "SELECT id FROM event_publication WHERE event_type=?"
                            + " AND serialized_event::jsonb->>'eventId'=? AND completion_date IS NULL",
                    UUID.class,
                    ItemEventRecorded.class.getName(),
                    recording.eventId().toString());
        }

        private void assertNoReviewOrResult(Recording recording) {
            var item = recording.item();
            assertThat(jdbc.queryForList(
                            "SELECT id FROM review WHERE workspace_id=? AND item_id=?",
                            UUID.class,
                            item.workspaceId(),
                            item.itemId()))
                    .isEmpty();
            assertThat(jdbc.queryForList(
                            "SELECT id FROM result WHERE workspace_id=? AND item_id=?",
                            UUID.class,
                            item.workspaceId(),
                            item.itemId()))
                    .isEmpty();
        }
    }

    enum Erasure {
        CHANNEL,
        RETENTION
    }

    /**
     * The sweep that offers a settled thread for review, and an erasure of that thread. Each order runs with a thread that
     * has no item yet, and with one whose item is live: the erasure then waits for the same item.
     */
    @Nested
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    class SweepAndErasure {
        /** The context fence, which an erasure takes after the channel and before the item. */
        private static final String FENCE = "pg_advisory_xact_lock(";

        @Autowired
        private MeetingTransactions meetings;

        @Autowired
        private SlackChannelErasure channelErasure;

        @Autowired
        private SlackRetentionPurger retention;

        @BeforeEach
        void noOtherThreads() {
            databaseTestUtils.cleanDatabase();
        }

        @ParameterizedTest
        @CsvSource({"CHANNEL,false", "CHANNEL,true", "RETENTION,false", "RETENTION,true"})
        void shouldLetTheErasureWaitForTheSweepAndEndTheItemThatItOffered(Erasure erasure, boolean known) {
            long ws = settledThread(known);

            var met = meetings.meet(
                    Tx.stopping(scheduler::sweepNow, "item_connect("), Tx.running(() -> erase(erasure, ws)));

            assertThat(met.secondWaited())
                    .as("the sweep holds the channel before it holds the item")
                    .isTrue();
            assertThat(met.first()).isEqualTo(1);
            assertThat(count("item", ws)).isEqualTo(1);
            assertNothingLeft(ws);
        }

        @ParameterizedTest
        @CsvSource({"CHANNEL,false", "CHANNEL,true", "RETENTION,false", "RETENTION,true"})
        void shouldKeepNoItemWhenTheSweepWaitsForTheErasure(Erasure erasure, boolean known) {
            long ws = settledThread(known);

            var met = meetings.meet(Tx.stopping(() -> erase(erasure, ws), FENCE), Tx.running(scheduler::sweepNow));

            assertThat(met.secondWaited())
                    .as("the erasure holds the channel before the sweep")
                    .isTrue();
            assertThat(met.second()).isZero();
            assertThat(count("item", ws)).isEqualTo(known ? 1 : 0);
            assertThat(count("item_event", ws)).isZero();
            assertNothingLeft(ws);
        }

        @Test
        void shouldWriteNoItemWhenTheConnectionEndsBeforeTheSweepWrites() {
            long ws = settledThread(false);

            var met = meetings.meet(
                    Tx.stopping(
                            () -> new TransactionTemplate(transactions).execute(status -> {
                                var connection = connections
                                        .findById(Objects.requireNonNull(jdbc.queryForObject(
                                                "SELECT id FROM connection WHERE workspace_id=?", Long.class, ws)))
                                        .orElseThrow();
                                ConnectionFixtures.removeAndKeepData(
                                        connection, Instant.now().plusSeconds(3600));
                                connections.saveAndFlush(connection);
                                return true;
                            }),
                            "update connection "),
                    Tx.running(scheduler::sweepNow));

            assertThat(met.secondWaited())
                    .as("the sweep waits for the end of the connection")
                    .isTrue();
            assertThat(met.second()).isZero();
            assertThat(count("item", ws)).isZero();
            assertThat(count("item_event", ws)).isZero();
        }

        private long settledThread(boolean known) {
            return Objects.requireNonNull(new TransactionTemplate(transactions).execute(status -> {
                var item = fixture(true).item();
                if (!known) jdbc.update("DELETE FROM item WHERE workspace_id=?", item.workspaceId());
                return item.workspaceId();
            }));
        }

        private boolean erase(Erasure erasure, long ws) {
            switch (erasure) {
                case CHANNEL -> channelErasure.erase(ws, "C1", Instant.now());
                case RETENTION ->
                    assertThat(retention.purgeWorkspaceBefore(ws, Instant.now()))
                            .isPositive();
            }
            return true;
        }

        private void assertNothingLeft(long ws) {
            assertThat(count("slack_thread", ws)).isZero();
            assertThat(count("slack_message", ws)).isZero();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM item WHERE workspace_id=? AND removed_at IS NULL", Long.class, ws))
                    .isZero();
            assertThat(jdbc.queryForObject(
                            "SELECT count(*) FROM item_connection WHERE workspace_id=? AND ended_at IS NULL",
                            Long.class,
                            ws))
                    .isZero();
        }

        private long count(String table, long ws) {
            return Objects.requireNonNull(
                    jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE workspace_id=?", Long.class, ws));
        }
    }

    private record Recording(ItemRef item, UUID eventId) {}

    private Fixture fixture() {
        return fixture(false);
    }

    private Fixture fixture(boolean eligibleForSweep) {
        var workspace = WorkspaceTestFixtures.saveWithSettings(
                workspaces, jdbc, WorkspaceTestFixtures.activeWorkspace("thread-source-" + UUID.randomUUID()));
        long workspaceId = workspace.getId();
        String teamId = "T" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
        var connection = new Connection(workspace.getId(), IntegrationKind.SLACK, new SlackConfig(teamId, null, null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connections.saveAndFlush(connection);
        var channel = new SlackMonitoredChannel();
        channel.setWorkspaceId(workspaceId);
        channel.setSlackTeamId(teamId);
        channel.setConnectionId(connection.getId());
        channel.setSlackChannelId("C1");
        channel.setConsentState(SlackMonitoredChannel.ConsentState.ACTIVE);
        channels.save(channel);
        var provider = providers
                .findByTypeAndServerUrl(IdentityProviderType.SLACK, "https://slack.com")
                .orElseGet(() -> providers.save(new IdentityProvider(IdentityProviderType.SLACK, "https://slack.com")));
        long first = human(workspace, Objects.requireNonNull(provider.getId()), teamId, "U1");
        long second = human(workspace, Objects.requireNonNull(provider.getId()), teamId, "U2");
        var thread = new SlackThread();
        thread.setSlackTeamId(teamId);
        thread.setConnectionId(connection.getId());
        thread.setWorkspaceId(workspaceId);
        thread.setSlackChannelId("C1");
        thread.setSlackThreadTs("1700000000.000000");
        thread.setLastTs(eligibleForSweep ? "1700000003.000000" : "1700000001.000000");
        thread.setMessageCount(eligibleForSweep ? 4 : 2);
        thread.setParticipantAccountIds(new long[] {first, second});
        threads.saveAndFlush(thread);
        message(workspaceId, teamId, first, "U1", "1700000000.000000", "First turn");
        message(workspaceId, teamId, second, "U2", "1700000001.000000", "Second turn");
        if (eligibleForSweep) {
            message(workspaceId, teamId, first, "U1", "1700000002.000000", "Third turn");
            message(workspaceId, teamId, second, "U2", "1700000003.000000", "Fourth turn");
        }
        var item = items.importRoot(
                new ItemRegistration(workspaceId, ThreadEvents.THREAD, thread.getId(), null), connection.getId());
        return new Fixture(item, second, Objects.requireNonNull(provider.getId()), teamId);
    }

    private long human(Workspace workspace, long providerId, String teamId, String subject) {
        var account = accounts.save(new Account("Human " + subject + " " + UUID.randomUUID()));
        var identity = new Identity();
        identity.setAccount(account);
        identity.setProviderId(providerId);
        identity.setProviderUserKey(subject);
        identity.setProviderTeamId(teamId);
        identity.setLinkedVia(Identity.LinkedVia.ROSTER);
        identities.saveAndFlush(identity);
        long accountId = Objects.requireNonNull(account.getId());
        memberships.createMembership(workspace, accountId, Membership.WorkspaceRole.MEMBER);
        return accountId;
    }

    private void message(long workspaceId, String teamId, long authorId, String subject, String ts, String text) {
        var message = new SlackMessage();
        message.setWorkspaceId(workspaceId);
        message.setSlackTeamId(teamId);
        message.setConnectionId(channels.findByWorkspaceIdAndSlackChannelId(workspaceId, "C1")
                .orElseThrow()
                .getConnectionId());
        message.setSlackChannelId("C1");
        message.setSlackTs(ts);
        message.setSlackThreadTs("1700000000.000000");
        message.setAuthorSlackUserId(subject);
        message.setAuthorAccountId(authorId);
        message.setText(text);
        messages.saveAndFlush(message);
    }

    private static CaptureRequest request() {
        return new CaptureRequest(
                UUID.randomUUID(), UUID.randomUUID(), 1, Set.of(ThreadCaptureSource.SOURCE), "3.4.0", 3);
    }

    private record Fixture(ItemRef item, long secondAccountId, long providerId, String teamId) {}

    private void assertUnavailable(ItemRef item, ItemCaptureCode code) {
        assertThatThrownBy(() -> source.pin(item, null))
                .isInstanceOfSatisfying(
                        ItemCaptureException.class,
                        failure -> assertThat(failure.code()).isEqualTo(code));
    }
}
