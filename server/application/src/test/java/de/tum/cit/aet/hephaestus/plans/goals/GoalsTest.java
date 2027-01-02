package de.tum.cit.aet.hephaestus.plans.goals;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.learning.LearningEntries;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataErasureAudit;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

@Tag("unit")
class GoalsTest {
    private final GoalRepository stored = mock(GoalRepository.class);
    private final OwnerScope owners = mock(OwnerScope.class);
    private final Removals removals = mock(Removals.class);
    private final PrivacyJournal journal = mock(PrivacyJournal.class);
    private final GoalRemovals removed = new GoalRemovals(stored, owners, journal);
    private final Goals goals = new Goals(
            stored,
            mock(LearningEntries.class),
            mock(Workspaces.class),
            owners,
            removals,
            removed,
            mock(PersonDataErasureAudit.class),
            Clock.systemUTC());

    @BeforeEach
    void signIn() {
        var jwt = Jwt.withTokenValue("token")
                .header("alg", "none")
                .subject("7")
                .claim("jti", UUID.randomUUID().toString())
                .build();
        SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
        when(owners.fromPrincipal(any())).thenReturn(7L);
        when(removals.holdForAccount(7, Removals.AccountWrite.RECORD)).thenReturn(true);
    }

    @AfterEach
    void signOut() {
        SecurityContextHolder.clearContext();
    }

    private static Goal goal(@Nullable Long workspace, @Nullable String words, Goal.@Nullable Chosen outcome) {
        return new Goal(
                UUID.randomUUID(),
                7,
                Goal.StartedBy.PERSON,
                workspace,
                new Goal.Content(words, outcome, false),
                Goal.State.ACTIVE,
                Instant.EPOCH);
    }

    private static AddGoalRequestDTO words(String words) {
        return new AddGoalRequestDTO(words, null, null);
    }

    @Test
    void shouldNotBringBackAGoalThatAPageStillShows() {
        assertThatThrownBy(() -> goals.save(
                        UUID.randomUUID(), new SaveGoalRequestDTO(3, Goal.State.ACTIVE, "Review faster", null, null)))
                .isInstanceOf(ResponseStatusException.class);
        verify(stored, never()).saveAndFlush(any());
    }

    @Test
    void shouldGiveARecreatedGoalAnIdThatNoDeletionNames() {
        var rows = new ArrayList<Goal>();
        when(stored.findByAccountIdOrderByCreatedAtAscIdAsc(7)).thenReturn(rows);
        when(stored.saveAndFlush(any())).thenAnswer(call -> {
            rows.add(call.getArgument(0));
            return call.getArgument(0);
        });
        goals.add(null, words("Review faster"));
        goals.add(null, words("Review faster"));
        assertThat(rows).hasSize(1);
        var first = rows.getFirst();
        when(stored.findByIdAndAccountId(first.getId(), 7)).thenReturn(Optional.of(first));
        goals.remove(first.getId(), 1);
        verify(journal).record(first.getId(), PrivacyJournalKind.RECORD_DELETED, Map.of("recordId", first.getId()));
        rows.clear();
        goals.add(null, words("Review faster"));
        assertThat(rows)
                .singleElement()
                .satisfies(goal -> assertThat(goal.getId()).isNotEqualTo(first.getId()));

        // A restore brings the first goal back beside the second one, and only the first goes again.
        rows.addFirst(first);
        removed.deleteAgain(7, Set.of(first.getId()));
        verify(stored).deleteAll(List.of(first));
    }

    @Test
    void shouldConfirmARepeatedRemovalOnlyFromTheJournal() {
        var gone = UUID.randomUUID();
        when(journal.confirmIfRecorded(
                        gone, PrivacyJournalKind.RECORD_DELETED, Map.<String, Object>of("recordId", gone)))
                .thenReturn(true);
        goals.remove(gone, 1);
        assertThatThrownBy(() -> goals.remove(UUID.randomUUID(), 1)).isInstanceOf(ResponseStatusException.class);
        verify(journal, never()).record(any(), any(), any());
    }

    @Test
    void shouldMakeTheGoalOfACallOnceAndNeverAfterThePersonRemovedIt() {
        var made = new ArrayList<Goal>();
        when(stored.saveAndFlush(any())).thenAnswer(call -> {
            Goal saved = call.getArgument(0);
            if (!made.contains(saved)) made.add(saved);
            when(stored.findByIdAndAccountId(saved.getId(), 7)).thenReturn(Optional.of(saved));
            return saved;
        });
        when(stored.findByAccountIdOrderByCreatedAtAscIdAsc(7)).thenReturn(made);
        goals.saveFromSession(1, 7, null, "call", "Write smaller tests", "active");
        goals.saveFromSession(1, 7, null, "call", "Write smaller tests", "active");
        assertThat(made).singleElement().satisfies(goal -> {
            assertThat(goal.getStartedBy()).isEqualTo(Goal.StartedBy.HEPHAESTUS);
            assertThat(goal.getWorkspaceId()).isEqualTo(1);
            assertThat(goal.isEverywhere()).isFalse();
            assertThat(goal.getRevision()).isEqualTo(1);
        });
        var id = made.getFirst().getId();
        goals.saveFromSession(1, 7, id, "later call", "Write smaller tests", "reached");
        assertThat(goals.forSession(1, 7)).singleElement().satisfies(goal -> {
            assertThat(goal.state()).isEqualTo(Goal.State.REACHED);
            assertThat(goal.revision()).isEqualTo(2);
        });
        goals.saveFromSession(1, 7, id, "last call", "Write smaller tests", "ended");
        assertThat(goals.forSession(1, 7)).isEmpty();
        assertThat(goals.list()).hasSize(1);

        made.clear();
        when(stored.findByIdAndAccountId(id, 7)).thenReturn(Optional.empty());
        when(journal.confirmIfRecorded(id, PrivacyJournalKind.RECORD_DELETED, Map.<String, Object>of("recordId", id)))
                .thenReturn(true);
        goals.saveFromSession(1, 7, null, "call", "Write smaller tests", "active");
        goals.saveFromSession(1, 7, id, "later call", "Write smaller tests", "active");
        assertThat(made).isEmpty();
    }

    @Test
    void shouldRefuseWordsThatAreTooLongFromThePageAndFromASession() {
        var longest = "a".repeat(Goals.MAX_WORDS);
        var tooLong = longest + "a";
        goals.add(null, words(longest));
        verify(stored).saveAndFlush(any());

        var goal = goal(1L, "Write smaller tests", null);
        var id = goal.getId();
        when(stored.findByIdAndAccountId(id, 7)).thenReturn(Optional.of(goal));
        for (ThrowingCallable refused : List.<ThrowingCallable>of(
                () -> goals.add(null, words(tooLong)),
                () -> goals.save(id, new SaveGoalRequestDTO(1, Goal.State.ACTIVE, tooLong, null, null)),
                () -> goals.saveFromSession(1, 7, null, "call", tooLong, "active"),
                () -> goals.saveFromSession(1, 7, id, "later call", tooLong, "active")))
            assertThatThrownBy(refused)
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            refusal -> assertThat(refusal.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        verify(stored).saveAndFlush(any());
    }

    /** A mark of a goal as reached sends only the state. */
    @Test
    void shouldKeepTheWordsAndTheOutcomeWhenOnlyTheStateChanges() {
        var goal = goal(1L, "Write smaller tests", new Goal.Chosen(1, 21, "Testing"));
        var id = goal.getId();
        when(stored.findByIdAndAccountId(id, 7)).thenReturn(Optional.of(goal));

        goals.save(id, new SaveGoalRequestDTO(1, Goal.State.REACHED, null, null, null));
        assertThat(goal.getWords()).isEqualTo("Write smaller tests");
        assertThat(goal.getOutcomeId()).isEqualTo(21);
        assertThat(goal.getRevision()).isEqualTo(2);

        goals.saveFromSession(1, 7, id, "call", "Write small tests", "active");
        goals.saveFromSession(1, 7, id, "later call", null, "reached");
        assertThat(goal.getWords()).isEqualTo("Write small tests");
        assertThat(goal.getWorkspaceId()).isEqualTo(1);
        assertThat(goal.getOutcomeId()).isEqualTo(21);

        // An empty text is a wish to remove it. One of the two stays.
        goals.save(id, new SaveGoalRequestDTO(4, Goal.State.ACTIVE, "", null, null));
        assertThat(goal.getWords()).isNull();
        assertThatThrownBy(() -> goals.save(id, new SaveGoalRequestDTO(5, Goal.State.ACTIVE, null, "", null)))
                .hasMessageContaining("Write a goal, or choose an outcome.");
        assertThat(goal.getOutcomeId()).isEqualTo(21);
    }

    @Test
    void shouldGiveASessionAGoalWithoutWordsOnlyWhereItCounts() {
        when(stored.findByAccountIdOrderByCreatedAtAscIdAsc(7))
                .thenReturn(List.of(goal(1L, null, new Goal.Chosen(1, 21, "Testing"))));
        assertThat(goals.forSession(1, 7)).hasSize(1);
        assertThat(goals.forSession(11, 7)).isEmpty();
        assertThat(goals.list()).hasSize(1);
    }

    @Test
    void shouldRefuseANewGoalWithoutWordsFromASession() {
        assertThatThrownBy(() -> goals.saveFromSession(1, 7, null, "call", null, "active"))
                .isInstanceOf(ResponseStatusException.class);
        verify(stored, never()).saveAndFlush(any());
    }

    @Test
    void shouldChangeNothingWhileTheAccountIsBeingErased() {
        when(removals.holdForAccount(anyLong(), eq(Removals.AccountWrite.RECORD)))
                .thenReturn(false);
        assertThatThrownBy(() -> goals.add(null, words("Review faster"))).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> goals.saveFromSession(1, 7, null, "call", "Review faster", "active"))
                .isInstanceOf(ResponseStatusException.class);
        verify(stored, never()).saveAndFlush(any());
    }
}
