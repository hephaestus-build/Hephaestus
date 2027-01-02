package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;

import de.tum.cit.aet.hephaestus.context.entities.items.ItemIndexService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringSwitchFixtures;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Answer;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Entry;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.EntryKey;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Intent;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemSends;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.People;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Place;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Problem;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.Sessions;
import de.tum.cit.aet.hephaestus.platform.privacy.PersonRows;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingNews;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingNews.About;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingNews.News;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingWords;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingsAdmitted;
import de.tum.cit.aet.hephaestus.reviews.checks.contract.FindingsDecided;
import de.tum.cit.aet.hephaestus.testconfig.BoardRows;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

/** What the plan of an item makes of the Findings that a review stored. Only the words of a Finding are fixed. */
class FindingPlansIntegrationTest extends AbstractFeedbackIntegrationTest {
    private static final String TEXT = "The upload has no error path.";

    @Autowired
    private ItemPlans plans;

    @Autowired
    private ItemSends sends;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private OwnerScope owners;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ApplicationEventPublisher publisher;

    @MockitoSpyBean
    private FindingWords words;

    @Autowired
    private List<PersonDataCatalog.ConversationStores> catalogs;

    private final UUID finding = UUID.randomUUID();
    private String statement = TEXT;
    private long author;
    private long reviewer;
    private long connection;

    @BeforeEach
    void letHephaestusCommentOnTheWork() {
        author = developerId;
        reviewer = anotherMember("reviewer");
        fixtureRows.update(
                "UPDATE account SET status='ACTIVE', feedback_delivery_enabled=true WHERE id IN (?,?)",
                author,
                reviewer);
        connection = Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT connection_id FROM item_connection WHERE workspace_id=? AND item_id=?",
                Long.class,
                workspace.getId(),
                itemId));
        MentoringSwitchFixtures.sharedTimesOff(workspace.getId(), 0);
        MentoringSwitchFixtures.allowShared(workspace.getId(), connection);
        doAnswer(call -> {
                    Collection<UUID> versions = call.getArgument(1);
                    return versions.stream()
                            .collect(Collectors.toMap(
                                    Function.identity(),
                                    _ -> new FindingWords.Words(finding, statement, null, List.of())));
                })
                .when(words)
                .of(anyLong(), any());
    }

    /** What is for the reviewer must not appear where the author reads it, and the other way round. */
    @Test
    void shouldTellTheAuthorOnTheWorkAndTheReviewerOnlyInPrivate() {
        UUID onlyForTheReviewer = UUID.randomUUID();
        admitted(
                said(finding, News.FIRST, new About(author, true), new About(reviewer, false)),
                said(onlyForTheReviewer, News.FIRST, new About(reviewer, false)));

        assertThat(entries())
                .extracting(Entry::key)
                .containsExactlyInAnyOrder(
                        key(author, Place.WORK),
                        key(author, Place.PRIVATE),
                        key(reviewer, Place.PRIVATE),
                        new EntryKey(onlyForTheReviewer, People.person(reviewer), Place.PRIVATE));
        assertThat(send("w1", key(reviewer, Place.WORK))).isInstanceOf(Answer.Refused.class);
        assertThat(send("w2", key(reviewer, Place.PRIVATE))).isInstanceOf(Answer.Refused.class);

        comment("w3");

        assertThat(entry(reviewer, Place.PRIVATE).state())
                .as("a comment for the author tells the reviewer nothing")
                .isEqualTo(Entry.State.PLANNED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"AUTHOR", "CONNECTION", "WORKSPACE"})
    void shouldTellTheAuthorOnlyInPrivateWhereNobodyAllowsAComment(String whoRefuses) {
        switch (whoRefuses) {
            case "AUTHOR" ->
                fixtureRows.update("UPDATE account SET feedback_delivery_enabled=false WHERE id=?", author);
            case "CONNECTION" ->
                PostgreSQLTestContainer.ownerJdbc()
                        .update(
                                "UPDATE mentoring_connection SET shared_enabled=false WHERE connection_id=?",
                                connection);
            default -> MentoringSwitchFixtures.turnSharedOff(workspace.getId());
        }

        admitted(said(finding, News.FIRST, new About(author, true)));

        assertThat(entries()).extracting(Entry::key).containsExactly(key(author, Place.PRIVATE));
    }

    /** Somebody who never signed in has no private conversation. */
    @Test
    void shouldReachAnAuthorWhoNeverSignedInOnlyOnTheWork() {
        long unclaimed = unclaimed("author-of-the-tool");

        admitted(said(finding, News.FIRST, new About(unclaimed, true)));

        assertThat(entries())
                .extracting(Entry::key)
                .containsExactly(new EntryKey(finding, People.toolAccount(unclaimed), Place.WORK));
    }

    @Test
    void shouldPlanNothingForAReviewerWhoNeverSignedIn() {
        admitted(said(finding, News.FIRST, new About(unclaimed("reviewer-of-the-tool"), false)));

        assertThat(entries()).isEmpty();
    }

    /** What nobody was told is dropped without a word. */
    @ParameterizedTest
    @EnumSource(
            value = News.class,
            names = {"REPAIRED", "WITHDRAWN", "LAPSED"})
    void shouldDropWhatWasNotSentWhenItNoLongerHolds(News news) {
        admitted(said(finding, News.FIRST, new About(author, true)));

        admitted(gone(news));

        assertThat(entries()).hasSize(2).allSatisfy(entry -> {
            assertThat(entry.state()).isEqualTo(Entry.State.CLOSED);
            assertThat(entry.owes()).isFalse();
        });
    }

    @ParameterizedTest
    @CsvSource({
        "AGAIN, OPEN, false",
        "CHANGED, OPEN, true",
        "REPAIRED, REPAIRED, false",
        "WITHDRAWN, WITHDRAWN, true",
        "LAPSED, LAPSED, false"
    })
    void shouldOweACorrectionOnlyWhenTheCommentIsNoLongerRight(News news, Problem.State state, boolean owes) {
        admitted(said(finding, News.FIRST, new About(author, true)));
        comment("w1");

        admitted(
                news == News.AGAIN || news == News.CHANGED ? said(finding, news, new About(author, true)) : gone(news));

        assertThat(plans.picture(workspace.getId(), itemId).problems())
                .singleElement()
                .satisfies(problem -> assertThat(problem.state()).isEqualTo(state));
        assertThat(entry(author, Place.WORK)).satisfies(entry -> {
            assertThat(entry.state()).isEqualTo(Entry.State.SAID);
            assertThat(entry.owes()).isEqualTo(owes);
        });
    }

    @Test
    void shouldTellAgainWhatReturnsAfterItWasWithdrawnBeforeAnybodyHeardIt() {
        admitted(said(finding, News.FIRST, new About(author, true)));
        admitted(gone(News.WITHDRAWN));

        admitted(said(finding, News.RETURNED, new About(author, true)));

        assertThat(entries())
                .hasSize(2)
                .allSatisfy(entry -> assertThat(entry.state()).isEqualTo(Entry.State.PLANNED));
    }

    @Test
    void shouldNotCommentAgainWhereTheAuthorHadTheCommentRemoved() {
        admitted(said(finding, News.FIRST, new About(author, true)));
        comment("w1");
        plans.removed(workspace.getId(), itemId, List.of("comment-w1"));
        admitted(gone(News.WITHDRAWN));

        admitted(said(finding, News.RETURNED, new About(author, true)));

        assertThat(entry(author, Place.WORK)).satisfies(entry -> {
            assertThat(entry.state()).isEqualTo(Entry.State.SAID);
            assertThat(entry.owes()).isFalse();
        });
        assertThat(send("w2", key(author, Place.WORK))).isInstanceOf(Answer.Refused.class);
    }

    @Test
    void shouldCorrectACommentOnceWhenAnAdminAgreesWithADispute() {
        admitted(said(finding, News.FIRST, new About(author, true)));
        comment("w1");
        var decided = new FindingsDecided(workspace.getId(), itemId, UUID.randomUUID(), List.of(gone(News.WITHDRAWN)));

        publish(decided);
        long after = plans.picture(workspace.getId(), itemId).n();
        publish(decided);

        assertThat(entry(author, Place.WORK).owes()).isTrue();
        assertThat(plans.picture(workspace.getId(), itemId).n())
                .as("the same decision is no second news")
                .isEqualTo(after);
    }

    @Test
    void shouldTellNobodyAboutEarlierWorkAndStillCorrectWhatWasSaid() {
        admitted(said(finding, News.FIRST, new About(author, true)));
        comment("w1");
        UUID earlier = UUID.randomUUID();
        fixtureRows.update(
                "UPDATE review SET origin='BACKFILL' WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);

        admitted(said(earlier, News.FIRST, new About(author, true), new About(reviewer, false)), gone(News.WITHDRAWN));

        assertThat(entries()).extracting(entry -> entry.key().problem()).containsOnly(finding);
        assertThat(entry(author, Place.WORK).owes()).isTrue();
    }

    /** The record of a board waits for the person who asked. A plan would speak before. */
    @Test
    void shouldPlanNothingForABoard() {
        long work = BoardRows.board(workspace.getId());
        items.submit(workspace.getId(), new ItemKind(ItemKind.CAPTURED_BOARD), work);
        long board = items.findSubmission(workspace.getId(), ItemKind.CAPTURED_BOARD, work)
                .orElseThrow()
                .itemId();

        publish(new FindingsAdmitted(
                workspace.getId(),
                board,
                reviewId,
                UUID.randomUUID(),
                "v1",
                List.of(said(finding, News.FIRST, new About(author, true)))));

        assertThat(PostgreSQLTestContainer.ownerJdbc()
                        .queryForObject(
                                "SELECT count(*) FROM feedback_delivery WHERE workspace_id=? AND item_id=?",
                                Long.class,
                                workspace.getId(),
                                board))
                .isZero();
    }

    @Test
    void shouldPlanOneNewStrengthOfAReviewForTheAuthorOnly() {
        UUID ofTheReviewer = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        admitted(
                strength(ofTheReviewer, News.FIRST, new About(reviewer, false)),
                strength(finding, News.FIRST, new About(author, true), new About(reviewer, false)),
                strength(second, News.FIRST, new About(author, true)));
        admitted(strength(second, News.AGAIN, new About(author, true)));

        assertThat(entries())
                .extracting(Entry::key)
                .containsExactlyInAnyOrder(key(author, Place.WORK), key(author, Place.PRIVATE));
        assertThat(send("w1", key(author, Place.WORK)))
                .as("it starts no comment")
                .isInstanceOf(Answer.Refused.class);
    }

    @Test
    void shouldTellNobodyAboutAStrengthOfEarlierWork() {
        fixtureRows.update(
                "UPDATE review SET origin='BACKFILL' WHERE workspace_id=? AND id=?", workspace.getId(), reviewId);

        admitted(strength(finding, News.FIRST, new About(author, true)));

        assertThat(entries()).isEmpty();
    }

    /** While a person is erased, the words of what is about them are not there. */
    @Test
    void shouldPlanNothingWithoutTheWordsOfTheFinding() {
        doReturn(Map.of()).when(words).of(anyLong(), any());

        admitted(said(finding, News.FIRST, new About(author, true)));

        assertThat(entries()).isEmpty();
    }

    /** The author is still told about the Finding, and its statement names the reviewer. */
    @Test
    void shouldStoreNoLoginOrNameOfAnErasedPersonInThePlan() {
        statement = "`mona-login` asked MonaKeller for an error path in uploads/mona-login.ts line 12.";
        admitted(said(finding, News.FIRST, new About(author, true), new About(reviewer, false)));
        comment("w1");
        admitted(said(finding, News.CHANGED, new About(author, true), new About(reviewer, false)));

        erasePlanRowsOf(reviewer);

        assertThat(entries())
                .extracting(Entry::key)
                .containsExactlyInAnyOrder(key(author, Place.WORK), key(author, Place.PRIVATE));
        assertThat(storedPlan())
                .isNotEmpty()
                .noneMatch(row -> row.contains("mona-login") || row.contains("MonaKeller"));
    }

    private void erasePlanRowsOf(long account) {
        var person = new PersonScope(account, List.of(), List.of());
        catalogs.stream()
                .flatMap(catalog -> catalog.contributors().stream())
                .filter(PersonRows.class::isInstance)
                .forEach(store -> transactions.executeWithoutResult(_ -> {
                    owners.ofJob(account);
                    store.erase(store.select(person), person);
                }));
    }

    /** Every row of every table that holds a part of the plan of the item. */
    private List<String> storedPlan() {
        return Stream.of(
                        "feedback_delivery",
                        "feedback_delivery_problem",
                        "feedback_delivery_ended_session",
                        "item_news",
                        "item_news_head",
                        "send_intent",
                        "send_pass",
                        "session_item_read")
                .flatMap(table -> PostgreSQLTestContainer.ownerJdbc()
                        .queryForList(
                                "SELECT to_jsonb(t)::text FROM " + table + " t WHERE item_id = ?", String.class, itemId)
                        .stream())
                .toList();
    }

    @Test
    void shouldTakeTheSameRunOnlyOnce() {
        var run = new FindingsAdmitted(
                workspace.getId(),
                itemId,
                reviewId,
                UUID.randomUUID(),
                "v1",
                List.of(said(finding, News.FIRST, new About(author, true))));
        publish(run);
        comment("w1");
        long after = plans.picture(workspace.getId(), itemId).n();

        publish(run);

        assertThat(plans.picture(workspace.getId(), itemId).n()).isEqualTo(after);
    }

    private void admitted(FindingNews... news) {
        publish(new FindingsAdmitted(workspace.getId(), itemId, reviewId, UUID.randomUUID(), "v1", List.of(news)));
    }

    /** As Reviews does: inside the transaction that stores the Findings. */
    private void publish(Object event) {
        transactions.executeWithoutResult(_ -> {
            owners.ofWorkspaceJob(workspace.getId());
            publisher.publishEvent(event);
        });
    }

    private static FindingNews said(UUID finding, News news, About... about) {
        return new FindingNews(finding, UUID.randomUUID(), news, false, "MINOR", List.of(about));
    }

    private static FindingNews strength(UUID finding, News news, About... about) {
        return new FindingNews(finding, UUID.randomUUID(), news, true, null, List.of(about));
    }

    private FindingNews gone(News news) {
        return new FindingNews(finding, UUID.randomUUID(), news, false, null, List.of());
    }

    private long unclaimed(String name) {
        var identity = new PersonIdentity(
                Objects.requireNonNull(ensureGitHubProvider().getId()),
                UUID.randomUUID().toString(),
                null);
        return people.ensureHuman(identity, name).requireAccountId();
    }

    private List<Entry> entries() {
        return plans.picture(workspace.getId(), itemId).entries();
    }

    private Entry entry(long person, Place place) {
        return entries().stream()
                .filter(entry -> entry.key().equals(key(person, place)))
                .findFirst()
                .orElseThrow();
    }

    private EntryKey key(long person, Place place) {
        return new EntryKey(finding, People.person(person), place);
    }

    /** The shared session tells the author on the work, and the tool confirms the comment. */
    private void comment(String send) {
        assertThat(send(send, key(author, Place.WORK))).isInstanceOf(Answer.Done.class);
        sends.receipt(workspace.getId(), itemId, send, "comment-" + send, List.of());
    }

    private Answer<Intent> send(String send, EntryKey told) {
        return sends.send(
                workspace.getId(),
                itemId,
                new ItemSends.Send(
                        send,
                        Sessions.shared(itemId),
                        Intent.Kind.TELL,
                        List.of(told),
                        List.of(),
                        plans.picture(workspace.getId(), itemId).n(),
                        statement,
                        List.of(),
                        Map.of(told, statement),
                        Set.of()));
    }
}
