package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.evidence.Looked;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringCards.Card;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringFeedbackNames.Named;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.page.RecurringFeedbackRows.RecurringFeedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.Conversations;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.MentoringPermission;
import de.tum.cit.aet.hephaestus.mentoring.conversations.settings.SwitchLevel;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts.Due;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts.Text;
import de.tum.cit.aet.hephaestus.mentoring.conversations.spi.RecurringFeedbackTexts.Work;
import de.tum.cit.aet.hephaestus.mentoring.conversations.together.ItemPlans;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.reviews.checks.feedback.dto.FeedbackResponseDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Conclusion;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Course;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Disagreement;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Problem;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Question;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CriterionAnswers.Written;
import de.tum.cit.aet.hephaestus.reviews.review.ProductItemQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class DueRecurringFeedbackTest extends BaseUnitTest {
    private static final long WORKSPACE = 4;
    private static final long PERSON = 9;
    private static final long CRITERION = 21;
    private static final long VERSION = 31;
    private static final Instant NOW = Instant.parse("2026-06-01T00:00:00Z");
    private static final Text TEXT =
            new Text("The reason is missing", "#12 and #11 give no reason.", "Start with the reason.");

    private final CriterionAnswers answers = mock(CriterionAnswers.class);
    private final RecurringCards cards = mock(RecurringCards.class);
    private final RecurringFeedbackRows rows = mock(RecurringFeedbackRows.class);
    private final RecurringFeedbackNames names = mock(RecurringFeedbackNames.class);
    private final ProductReferenceQuery items = mock(ProductReferenceQuery.class);
    private final ProductItemQuery work = mock(ProductItemQuery.class);
    private final MentoringPermission permission = mock(MentoringPermission.class);
    private final ItemPlans plans = mock(ItemPlans.class);
    private final Removals removals = mock(Removals.class);
    private final DueRecurringFeedback feedback = new DueRecurringFeedback(
            answers,
            cards,
            rows,
            names,
            items,
            work,
            permission,
            plans,
            removals,
            new TransactionTemplate(mock(PlatformTransactionManager.class)),
            Clock.fixed(NOW, ZoneOffset.UTC));

    private final List<Problem> problems = new ArrayList<>();
    private final Set<UUID> disputed = new HashSet<>();
    private final Set<UUID> asksOtherwiseNow = new HashSet<>();

    @BeforeEach
    void setUp() {
        privateConversations(true);
        asked(true);
        when(answers.unmet(WORKSPACE, PERSON, NOW.minus(Duration.ofDays(90)))).thenReturn(Set.of(CRITERION));
        when(answers.problems(eq(WORKSPACE), eq(PERSON), eq(CRITERION), any()))
                .thenAnswer(call -> problems.stream()
                        .filter(problem -> !problem.at().isBefore(call.getArgument(3)))
                        .toList());
        when(answers.courses(eq(WORKSPACE), eq(PERSON), any())).thenAnswer(call -> {
            Collection<Written> written = call.getArgument(2);
            return written.stream().collect(Collectors.toMap(Written::id, this::course));
        });
        when(names.of(eq(WORKSPACE), any())).thenReturn(Map.of(VERSION, new Named("Descriptions", null, null)));
        when(work.readableByAi(eq(WORKSPACE), any()))
                .thenAnswer(call -> Set.copyOf(call.<Collection<Long>>getArgument(1)));
        when(items.modelLabels(eq(WORKSPACE), any())).thenReturn(Map.of(12L, "#12"));
        when(removals.holdForAccount(PERSON, Removals.AccountWrite.CONTENT)).thenReturn(true);
        problem(12, 1, false);
        problem(11, 2, false);
    }

    @Test
    void shouldGiveTheWriterTheWorkThatDidNotMeetTheSameQuestion() {
        var due = feedback.due(WORKSPACE, PERSON);

        assertThat(due).hasSize(1);
        assertThat(due.getFirst().name()).isEqualTo("Descriptions");
        assertThat(due.getFirst().question()).isEqualTo("Does it give the reason?");
        assertThat(due.getFirst().work())
                .containsExactly(
                        new Work(12, "#12", NOW.minus(Duration.ofDays(1)), "No reason", List.of("It gives no reason.")),
                        new Work(11, null, NOW.minus(Duration.ofDays(2)), "No reason", List.of("It gives no reason.")));
    }

    @Test
    void shouldNeedMoreThanOnePieceOfWork() {
        problems.removeLast();
        assertThat(feedback.due(WORKSPACE, PERSON)).isEmpty();
    }

    @Test
    void shouldLeaveOutWhatThePersonDisputes() {
        disputed.add(problems.getFirst().check());
        assertThat(feedback.due(WORKSPACE, PERSON)).isEmpty();
    }

    @Test
    void shouldLeaveOutAnAnswerToAQuestionThatNowHasOtherWords() {
        asksOtherwiseNow.add(problems.getLast().check());
        assertThat(feedback.due(WORKSPACE, PERSON)).isEmpty();
    }

    @Test
    void shouldNotWriteAboutOldWorkAlone() {
        problems.clear();
        problem(12, 1, true);
        problem(11, 2, true);
        assertThat(feedback.due(WORKSPACE, PERSON)).isEmpty();
        problem(10, 3, false);
        assertThat(feedback.due(WORKSPACE, PERSON)).hasSize(1);
    }

    @Test
    void shouldNotWriteAboutAQuestionThatNoWorkflowAsksNow() {
        asked(false);
        assertThat(feedback.due(WORKSPACE, PERSON)).isEmpty();
    }

    @Test
    void shouldWriteNothingWhileTheWorkspaceOrThePersonPausesFeedback() {
        privateConversations(false);
        assertThat(feedback.due(WORKSPACE, PERSON)).isEmpty();
        privateConversations(true);
        when(plans.quietUntil(WORKSPACE, PERSON)).thenReturn(NOW.plusSeconds(1));
        assertThat(feedback.due(WORKSPACE, PERSON)).isEmpty();
        assertThat(feedback.save(WORKSPACE, PERSON, UUID.randomUUID(), TEXT, Set.of()))
                .isPresent();
        when(plans.quietUntil(WORKSPACE, PERSON)).thenReturn(null);
        assertThat(feedback.due(WORKSPACE, PERSON)).hasSize(1);
    }

    @Test
    void shouldWaitFourteenDaysAfterTheLastText() {
        previous(Duration.ofDays(14).minusSeconds(1), null);
        assertThat(feedback.due(WORKSPACE, PERSON)).isEmpty();
        previous(Duration.ofDays(14), null);
        assertThat(feedback.due(WORKSPACE, PERSON)).hasSize(1);
    }

    /** The open text says what came before it, and a closed one ended what came before its end. */
    @Test
    void shouldCountOnlyWorkSinceTheLastText() {
        problems.clear();
        problem(12, 1, false);
        problem(11, 25, false);
        previous(Duration.ofDays(20), null);
        assertThat(feedback.due(WORKSPACE, PERSON)).isEmpty();
        previous(Duration.ofDays(30), null);
        assertThat(feedback.due(WORKSPACE, PERSON)).hasSize(1);
        previous(Duration.ofDays(30), Duration.ofDays(10));
        assertThat(feedback.due(WORKSPACE, PERSON)).isEmpty();
    }

    @Test
    void shouldReplaceAnOpenTextAndNoClosedOne() {
        var open = previous(Duration.ofDays(20), null);
        assertThat(saved().replaces()).isEqualTo(open);
        previous(Duration.ofDays(20), Duration.ofDays(10));
        assertThat(saved().replaces()).isNull();
    }

    @Test
    void shouldSaveWhatTheTextRestsOn() {
        var due = onlyDue();
        assertThat(feedback.save(WORKSPACE, PERSON, due.id(), TEXT, Set.of())).isEmpty();
        var row = lastRow();
        assertThat(row.id()).isEqualTo(due.id());
        assertThat(row.account()).isEqualTo(PERSON);
        assertThat(row.criterion()).isEqualTo(CRITERION);
        assertThat(row.preparedAt()).isEqualTo(NOW);
        assertThat(row.checks()).isEqualTo(problems.stream().map(Problem::check).collect(Collectors.toSet()));
    }

    /** The answers speak for their own work, and nothing speaks for the other work that the writer saw. */
    @Test
    void shouldSaveWhatTheWriterLookedAtBesideTheWorkOfTheAnswers() {
        var due = onlyDue();
        feedback.save(WORKSPACE, PERSON, due.id(), TEXT, Set.of("12", "11", "34", "code:5"));
        verify(rows).add(any(), eq(Set.of("34", "code:5")));
        feedback.save(WORKSPACE, PERSON, due.id(), TEXT, null);
        verify(rows).add(any(), eq(Set.of(Looked.unknown(WORKSPACE))));
    }

    @Test
    void shouldSaveTheSameTextOnce() {
        var due = onlyDue();
        when(rows.exists(WORKSPACE, PERSON, due.id())).thenReturn(true);
        assertThat(feedback.save(WORKSPACE, PERSON, due.id(), TEXT, Set.of())).isEmpty();
        verify(rows, never()).add(any(), any());
    }

    @Test
    void shouldRefuseATextWhoseWorkChangedMeanwhile() {
        var due = onlyDue();
        problem(10, 0, false);
        assertThat(feedback.save(WORKSPACE, PERSON, due.id(), TEXT, Set.of())).isPresent();
        verify(rows, never()).add(any(), any());
    }

    @Test
    void shouldSaveNothingForAPersonWhoIsBeingErased() {
        var due = onlyDue();
        when(removals.holdForAccount(PERSON, Removals.AccountWrite.CONTENT)).thenReturn(false);
        assertThat(feedback.save(WORKSPACE, PERSON, due.id(), TEXT, Set.of())).isPresent();
        verify(rows, never()).add(any(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"Ask @maya.", "See https://example.test/a.", "<b>Look</b>", "![A](https://example.test/a)"})
    void shouldRefuseWhatNoFeedbackMayHold(String words) {
        var due = onlyDue();
        assertThat(feedback.save(WORKSPACE, PERSON, due.id(), new Text("Reason", words, "Add it."), Set.of()))
                .get()
                .asString()
                .startsWith("Rewrite text without");
        verify(rows, never()).add(any(), any());
    }

    @Test
    void shouldRefuseATextThatIsTooLong() {
        var due = onlyDue();
        for (var text : List.of(
                new Text("a".repeat(256), "b", "c"),
                new Text("a", "b".repeat(8000), "c"),
                new Text("a", "b", "c".repeat(2001))))
            assertThat(feedback.save(WORKSPACE, PERSON, due.id(), text, Set.of()))
                    .isPresent();
        verify(rows, never()).add(any(), any());
    }

    private Due onlyDue() {
        var due = feedback.due(WORKSPACE, PERSON);
        assertThat(due).hasSize(1);
        return due.getFirst();
    }

    private RecurringFeedback saved() {
        assertThat(feedback.save(WORKSPACE, PERSON, onlyDue().id(), TEXT, Set.of()))
                .isEmpty();
        return lastRow();
    }

    private RecurringFeedback lastRow() {
        var row = ArgumentCaptor.forClass(RecurringFeedback.class);
        verify(rows, atLeastOnce()).add(row.capture(), any());
        return row.getValue();
    }

    private void privateConversations(boolean on) {
        when(permission.off(WORKSPACE, null, Conversations.PRIVATE))
                .thenReturn(on ? Optional.empty() : Optional.of(SwitchLevel.WORKSPACE));
    }

    private void asked(boolean asked) {
        when(answers.questions(anyLong(), any()))
                .thenReturn(Map.of(VERSION, new Question(CRITERION, "", List.of(), Set.of(), asked)));
    }

    private void problem(long item, int daysAgo, boolean backfill) {
        problems.add(new Problem(
                UUID.randomUUID(),
                UUID.randomUUID(),
                item,
                NOW.minus(Duration.ofDays(daysAgo)),
                VERSION,
                "Does it give the reason?",
                "No reason",
                backfill,
                List.of(new Conclusion(UUID.randomUUID(), UUID.randomUUID(), "It gives no reason."))));
        problems.sort((one, other) -> other.at().compareTo(one.at()));
    }

    private Course course(Written written) {
        var own = problems.stream()
                .filter(problem -> written.checks().contains(problem.check()))
                .toList();
        boolean says = own.stream().map(Problem::check).anyMatch(disputed::contains);
        boolean changed = own.stream().map(Problem::check).anyMatch(asksOtherwiseNow::contains);
        return new Course(
                own, Set.of(), List.of(), changed ? NOW : null, says ? new Disagreement(NOW, "It does.") : null);
    }

    private UUID previous(Duration age, @Nullable Duration closedAgo) {
        var id = UUID.randomUUID();
        var row = new RecurringFeedback(
                id,
                WORKSPACE,
                PERSON,
                CRITERION,
                "Before",
                "Before",
                null,
                NOW.minus(age),
                null,
                null,
                Set.of(UUID.randomUUID()));
        var card = new Card(
                row,
                false,
                true,
                new Course(List.of(), Set.of(), List.of(), null, null),
                FeedbackResponseDTO.empty(),
                closedAgo == null ? null : FeedbackClosure.onOwnPage(NOW.minus(closedAgo), null, null, null),
                null);
        when(cards.newest(WORKSPACE, PERSON)).thenReturn(Map.of(CRITERION, card));
        return id;
    }
}
