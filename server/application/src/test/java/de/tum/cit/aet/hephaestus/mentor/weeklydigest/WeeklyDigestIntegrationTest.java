package de.tum.cit.aet.hephaestus.mentor.weeklydigest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.conversation.Conversation;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntry;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDTO;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryDraft;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationEntryService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationRedaction;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationService;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTimeline;
import de.tum.cit.aet.hephaestus.mentor.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasis;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackBasisRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.TeamReviewRows;
import de.tum.cit.aet.hephaestus.reviews.spi.EvidenceAuthorization;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultMarkKind;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WeeklyDigestTestFixtures;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmSourceFingerprints;
import java.sql.Timestamp;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import tools.jackson.databind.ObjectMapper;

/**
 * A weekly digest that was written before the digest was retired stays readable: its live rendering, from the facts
 * of its local week, and its erasure with the rest of the conversation. The evidence authorization boundary permits
 * every stored result of the workspace, as in the other review-evidence tests.
 */
class WeeklyDigestIntegrationTest extends BaseIntegrationTest {

    private static final ZoneId BERLIN = ZoneId.of("Europe/Berlin");

    @MockitoBean
    EvidenceAuthorization evidenceAuthorization;

    @MockitoBean
    ScmSourceFingerprints sourceFingerprints;

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private ItemRepository itemRepository;

    @Autowired
    private IdentityProviderRepository identityProviderRepository;

    @Autowired
    private IdentityRepository identityRepository;

    @Autowired
    private FeedbackRepository feedbackRepository;

    @Autowired
    private FeedbackBasisRepository basisRepository;

    @Autowired
    private FeedbackCopyRepository copyRepository;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private WeeklyDigestFacts facts;

    @Autowired
    private ConversationService conversations;

    @Autowired
    private ConversationEntryService entries;

    @Autowired
    private ConversationTimeline timeline;

    @Autowired
    private ConversationRedaction redaction;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    private Scenario scenario;
    private long workspaceId;
    private long accountId;
    /** The local week before this one, which the digests of the tests describe. */
    private WeeklyDigestWindow week;

    /** One piece of feedback with the result and problem it rests on. */
    private record Piece(Feedback feedback, Result result, UUID problemId) {
        UUID id() {
            return feedback.getId();
        }
    }

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        when(evidenceAuthorization.permitsAll(anyLong(), anyCollection(), any()))
                .thenAnswer(invocation -> sameWorkspace(invocation.getArgument(0), invocation.getArgument(1)));
        when(evidenceAuthorization.permitsForNewDelivery(anyLong(), anyCollection(), any()))
                .thenAnswer(invocation -> sameWorkspace(
                        invocation.getArgument(0),
                        invocation.<Collection<Result>>getArgument(1).stream()
                                .map(Result::facts)
                                .toList()));
        when(sourceFingerprints.supports(any())).thenReturn(true);
        when(sourceFingerprints.fingerprints(any(), any(), any(), any()))
                .thenReturn(Map.of(new SourceKind("scm.pull-request.diff"), "a".repeat(64)));
        scenario = data.scenario();
        workspaceId = scenario.workspace().getId();
        accountId = Objects.requireNonNull(scenario.account().getId());
        // The person-data write fence admits an account with an identity only.
        IdentityProvider github = identityProviderRepository
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(() -> identityProviderRepository.save(
                        new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")));
        Identity identity = new Identity();
        identity.setAccount(scenario.account());
        identity.setProviderId(Objects.requireNonNull(github.getId()));
        identity.setProviderUserKey("weekly-digest-" + accountId);
        identityRepository.saveAndFlush(identity);
        week = new WeeklyDigestWindow(
                LocalDate.now(BERLIN)
                        .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                        .minusWeeks(1),
                BERLIN);
    }

    @Test
    void shouldListOnlyFeedbackThatReachedTheDeveloperOnTheWorkOrInConversationWhenTheDigestIsRead() {
        Piece onTheWork = save(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, inWeek(1));
        Piece unconfirmed = save(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, inWeek(2));
        Piece inConversation = save(FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, inWeek(3));
        // A copy appeared on the work before another one failed.
        Piece partlyDelivered = save(FeedbackDestination.ON_WORK, FeedbackState.FAILED, inWeek(4), inWeek(4));
        // Feedback that did not reach the developer, which the digest never lists.
        Piece onThePage = save(FeedbackDestination.PRACTICE_PAGE, FeedbackState.DELIVERED, inWeek(2));
        Piece awaitingApproval = save(FeedbackDestination.ON_WORK, FeedbackState.AWAITING_APPROVAL, inWeek(3));
        Piece failed = save(FeedbackDestination.ON_WORK, FeedbackState.FAILED, inWeek(3));
        Piece noCopy = save(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, inWeek(3), null);
        Piece ready = save(FeedbackDestination.CONVERSATION, FeedbackState.READY, inWeek(3));
        Piece unconfirmedInConversation = save(FeedbackDestination.CONVERSATION, FeedbackState.UNCONFIRMED, inWeek(3));

        WeeklyDigestDTO digest = render(new WeeklyDigestPayload(
                week,
                List.of(
                        onTheWork.id(),
                        unconfirmed.id(),
                        inConversation.id(),
                        partlyDelivered.id(),
                        onThePage.id(),
                        awaitingApproval.id(),
                        failed.id(),
                        noCopy.id(),
                        ready.id(),
                        unconfirmedInConversation.id()),
                List.of()));

        assertThat(digest.feedback())
                .extracting(WeeklyDigestFeedbackDTO::feedbackId)
                .containsExactly(onTheWork.id(), unconfirmed.id(), inConversation.id(), partlyDelivered.id());
        assertThat(digest.weekStart()).isEqualTo(week.weekStart());
        assertThat(digest.timeZone()).isEqualTo("Europe/Berlin");
    }

    @Test
    void shouldHoldNoFeedbackOfATeamReviewOrRestingOnATeamResult() {
        Piece shown = save(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, inWeek(1));
        Piece ofTeam = save(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, inWeek(2));
        Piece restsOnTeam = save(FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, inWeek(3));
        var teams = new TeamReviewRows(JdbcClient.create(jdbcTemplate));
        teams.readBy(ofTeam.result().getReviewId(), teams.team(workspaceId, accountId));
        // The digest's own team filter, behind the basis trigger: a shown piece that also rests on the team result.
        teams.basisAcrossTheBoundary(restsOnTeam.id(), ofTeam.result(), 1);

        WeeklyDigestDTO digest =
                render(new WeeklyDigestPayload(week, List.of(shown.id(), ofTeam.id(), restsOnTeam.id()), List.of()));

        assertThat(digest.feedback())
                .extracting(WeeklyDigestFeedbackDTO::feedbackId)
                .containsExactly(shown.id());
    }

    @Test
    void shouldCountPracticePageFeedbackPreparedInTheWeekAsWaitingWhenItIsUnread() {
        save(
                FeedbackDestination.PRACTICE_PAGE,
                FeedbackState.READY,
                week.start().plusSeconds(45));
        // Unread from an earlier week: it waits too, but the count is of this week's.
        save(
                FeedbackDestination.PRACTICE_PAGE,
                FeedbackState.READY,
                week.start().minus(Duration.ofDays(3)));

        WeeklyDigestDTO digest = render(new WeeklyDigestPayload(week, List.of(), List.of()));

        assertThat(digest.waiting()).isEqualTo(1);
        assertThat(digest.feedback()).isEmpty();
    }

    @Test
    void shouldListNoChangeThatTheDigestDidNotHold() {
        Piece piece = save(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, inWeek(1));

        WeeklyDigestDTO heldNothing = render(new WeeklyDigestPayload(week, List.of(piece.id()), List.of()));

        assertThat(heldNothing.changes()).isEmpty();
    }

    @Test
    void shouldLinkConversationFeedbackToTheHephaestusMessageUntilTheMessageIsErased() {
        Piece inConversation = save(FeedbackDestination.CONVERSATION, FeedbackState.DELIVERED, inWeek(1));
        Conversation main = conversations.findOrCreateMain(workspaceId, accountId);
        UUID answer = entries.append(
                        workspaceId,
                        main.getId(),
                        new ConversationEntryDraft(
                                ConversationEntry.Kind.ANSWER,
                                ConversationEntry.Surface.APP,
                                "That is what I saw.",
                                null,
                                null,
                                null,
                                null))
                .getId();
        UUID copyId = UUID.randomUUID();
        copyRepository.saveAndFlush(FeedbackCopy.builder()
                .id(copyId)
                .workspaceId(workspaceId)
                .feedbackId(inConversation.id())
                .kind(FeedbackCopyKind.CHAT_TURN)
                .position(0)
                .state(FeedbackCopyState.POSTED)
                .writeKey(copyId.toString())
                .writeStartedAt(inWeek(1))
                .postedAt(inWeek(1))
                .conversationEntryId(answer)
                .createdAt(inWeek(1))
                .build());
        write(new WeeklyDigestPayload(week, List.of(inConversation.id()), List.of()));

        assertThat(digestOnTheTimeline().feedback()).singleElement().satisfies(row -> {
            assertThat(row.feedbackId()).isEqualTo(inConversation.id());
            assertThat(row.destination()).isEqualTo(FeedbackDestination.CONVERSATION);
            assertThat(row.conversationEntryId()).isEqualTo(answer);
            assertThat(row.item()).isNull();
        });

        redaction.redact(List.of(answer));

        assertThat(digestOnTheTimeline().feedback())
                .singleElement()
                .satisfies(row -> assertThat(row.conversationEntryId()).isNull());
    }

    @Test
    void shouldShowWithdrawnFeedbackByItsPracticeAndHideFeedbackWhenItsEvidenceCannotBeShown() {
        Piece hidden = save(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, inWeek(1));
        Piece withdrawn = save(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, inWeek(2));
        write(new WeeklyDigestPayload(week, List.of(hidden.id(), withdrawn.id()), List.of()));

        assertThat(digestOnTheTimeline().feedback())
                .extracting(WeeklyDigestFeedbackDTO::feedbackId)
                .containsExactly(hidden.id(), withdrawn.id());
        assertThat(digestOnTheTimeline().feedback())
                .allSatisfy(row -> assertThat(row.item()).isNotNull());

        jdbcTemplate.update(
                "INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,note,decided_at)"
                        + " VALUES (?,?,?,'WITHDRAW','Wrong about the work',?)",
                UUID.randomUUID(),
                workspaceId,
                withdrawn.id(),
                Timestamp.from(Instant.now()));
        data.mark(hidden.result(), ResultMarkKind.INCORRECT, accountId);

        WeeklyDigestDTO now = digestOnTheTimeline();
        assertThat(now.feedback()).singleElement().satisfies(row -> {
            assertThat(row.feedbackId()).isEqualTo(withdrawn.id());
            assertThat(row.withdrawn()).isTrue();
            assertThat(row.item()).isNull();
            assertThat(row.practiceSlug()).isEqualTo(scenario.practice().getSlug());
        });
    }

    @Test
    void shouldListReplacedFeedbackWhenItReachedTheDeveloperInTheWeek() {
        Piece replacedInTheWeek = save(FeedbackDestination.ON_WORK, FeedbackState.REPLACED, inWeek(1));
        Piece replacedLater = save(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, inWeek(2));
        write(new WeeklyDigestPayload(week, List.of(replacedInTheWeek.id(), replacedLater.id()), List.of()));

        jdbcTemplate.update("UPDATE feedback SET state='REPLACED' WHERE id=?", replacedLater.id());

        assertThat(digestOnTheTimeline().feedback())
                .extracting(WeeklyDigestFeedbackDTO::feedbackId, WeeklyDigestFeedbackDTO::replaced)
                .containsExactly(tuple(replacedInTheWeek.id(), true), tuple(replacedLater.id(), true));
        assertThat(digestOnTheTimeline().feedback().getFirst().item())
                .isNotNull()
                .extracting(item -> item.id())
                .isEqualTo(Long.toString(replacedInTheWeek.result().getItemId()));
    }

    @Test
    void shouldShowThePresentTitleOfAPracticeThatChangedAfterTheResult() {
        Piece piece = save(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, inWeek(1));
        practiceVersions.append(
                scenario.practice(),
                DefinitionTestFixtures.rename(
                        practiceVersions.definitionOf(scenario.practice().getCurrentVersion()), "Present title"),
                null);

        assertThat(render(new WeeklyDigestPayload(week, List.of(piece.id()), List.of()))
                        .feedback())
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.practiceName()).isEqualTo("Present title");
                    assertThat(row.practiceSlug()).isEqualTo(scenario.practice().getSlug());
                });
    }

    @Test
    void shouldRenderTwoDigestsInTheirOrderWhenAPageHoldsBoth() {
        WeeklyDigestWindow earlier = new WeeklyDigestWindow(week.weekStart().minusWeeks(1), BERLIN);
        Piece lastWeek = save(
                FeedbackDestination.ON_WORK,
                FeedbackState.DELIVERED,
                earlier.start().plus(Duration.ofDays(1)).plus(Duration.ofHours(10)));
        Piece thisWeek = save(FeedbackDestination.ON_WORK, FeedbackState.DELIVERED, inWeek(1));
        WeeklyDigestPayload first = new WeeklyDigestPayload(earlier, List.of(lastWeek.id()), List.of());
        WeeklyDigestPayload second = new WeeklyDigestPayload(week, List.of(thisWeek.id()), List.of());

        List<WeeklyDigestFacts.Rendered> both = facts.render(workspaceId, accountId, List.of(first, second));

        assertThat(both)
                .extracting(rendered -> rendered.digest().weekStart())
                .containsExactly(earlier.weekStart(), week.weekStart());
        assertThat(both.getFirst().digest().feedback())
                .extracting(WeeklyDigestFeedbackDTO::feedbackId)
                .containsExactly(lastWeek.id());
        assertThat(both.getLast().digest().feedback())
                .extracting(WeeklyDigestFeedbackDTO::feedbackId)
                .containsExactly(thisWeek.id());
    }

    private static Set<UUID> sameWorkspace(long workspaceId, Collection<ResultFacts> results) {
        return results.stream()
                .filter(result -> result.workspaceId() == workspaceId)
                .map(ResultFacts::id)
                .collect(Collectors.toSet());
    }

    private WeeklyDigestDTO render(WeeklyDigestPayload payload) {
        return facts.render(workspaceId, accountId, List.of(payload)).getFirst().digest();
    }

    private Instant inWeek(int day) {
        return week.start().plus(Duration.ofDays(day)).plus(Duration.ofHours(10));
    }

    /** A digest that an earlier release wrote: an entry of the developer's main conversation. */
    private void write(WeeklyDigestPayload payload) {
        Conversation main = conversations.findOrCreateMain(workspaceId, accountId);
        entries.append(
                workspaceId,
                main.getId(),
                WeeklyDigestTestFixtures.historical(
                        "Weekly digest for " + week.weekStart(),
                        objectMapper.valueToTree(payload),
                        "weekly-digest:" + UUID.randomUUID()));
    }

    private WeeklyDigestDTO digestOnTheTimeline() {
        return timeline.entries(workspaceId, accountId, null, 50).content().stream()
                .filter(entry -> entry.kind() == ConversationEntryDTO.Kind.DIGEST)
                .map(ConversationEntryDTO::digest)
                .filter(Objects::nonNull)
                .findFirst()
                .orElseThrow();
    }

    /** A piece delivered at {@code at} when its state says it was delivered. */
    private Piece save(FeedbackDestination destination, FeedbackState state, Instant at) {
        boolean delivered = state == FeedbackState.DELIVERED
                || state == FeedbackState.UNCONFIRMED
                || state == FeedbackState.REPLACED;
        return save(destination, state, at, delivered ? at : null);
    }

    /**
     * One piece of feedback on its own item, resting on one result with one problem that was recorded a minute
     * before {@code at}. The piece was prepared half a minute before {@code at}.
     */
    private Piece save(
            FeedbackDestination destination, FeedbackState state, Instant at, @Nullable Instant deliveredAt) {
        Item item = new Item();
        item.setWorkspaceId(workspaceId);
        item.setKind(scenario.item().getKind());
        item.setSourceId(ThreadLocalRandom.current().nextLong(1_000_000_000_000L, Long.MAX_VALUE));
        item.setCreatedAt(week.start().minus(Duration.ofDays(30)));
        itemRepository.saveAndFlush(item);
        Result result = data.result(
                new Scenario(scenario.workspace(), scenario.account(), scenario.practice(), item),
                ResultOutcome.NOT_MET,
                at.minusSeconds(60));
        UUID problemId = Objects.requireNonNull(jdbcTemplate.queryForObject(
                "SELECT id FROM problem WHERE workspace_id=? AND result_id=?",
                UUID.class,
                workspaceId,
                result.getId()));
        Feedback feedback = feedbackRepository.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .reviewId(result.getReviewId())
                .itemKind(
                        destination == FeedbackDestination.PRACTICE_PAGE
                                ? null
                                : scenario.item().getKind().value())
                .itemId(destination == FeedbackDestination.PRACTICE_PAGE ? null : result.getItemId())
                .developerId(accountId)
                .destination(destination)
                .state(state)
                .body("Link the issue the change resolves.")
                .createdAt(at.minusSeconds(30))
                .deliveredAt(deliveredAt)
                .build());
        basisRepository.saveAndFlush(FeedbackBasis.builder()
                .id(UUID.randomUUID())
                .workspaceId(workspaceId)
                .feedbackId(feedback.getId())
                .resultId(result.getId())
                .problemId(problemId)
                .developerId(accountId)
                .ordinal(0)
                .build());
        return new Piece(feedback, result, problemId);
    }
}
