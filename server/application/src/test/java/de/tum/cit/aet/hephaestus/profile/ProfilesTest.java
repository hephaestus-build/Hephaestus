package de.tum.cit.aet.hephaestus.profile;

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
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.AddLearningGoalDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.AddOwnNoteDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.SaveFeedbackPreferenceDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.SaveLearningGoalDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.SaveOwnNoteDTO;
import de.tum.cit.aet.hephaestus.profile.goals.LearningGoal;
import de.tum.cit.aet.hephaestus.profile.goals.LearningGoalRepository;
import de.tum.cit.aet.hephaestus.profile.preferences.FeedbackPreference;
import de.tum.cit.aet.hephaestus.profile.preferences.FeedbackPreferenceRepository;
import de.tum.cit.aet.hephaestus.profile.privacy.ProfileRemovalAdapter;
import de.tum.cit.aet.hephaestus.profile.reflections.OwnNote;
import de.tum.cit.aet.hephaestus.profile.reflections.OwnNoteRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

@Tag("unit")
class ProfilesTest {
    private final LearningGoalRepository goals = mock(LearningGoalRepository.class);
    private final FeedbackPreferenceRepository preferences = mock(FeedbackPreferenceRepository.class);
    private final OwnNoteRepository notes = mock(OwnNoteRepository.class);
    private final OwnerScope owners = mock(OwnerScope.class);
    private final Removals removals = mock(Removals.class);
    private final PrivacyJournal journal = mock(PrivacyJournal.class);
    private final ProfileRemovalAdapter removed = new ProfileRemovalAdapter(goals, preferences, notes, owners, journal);
    private final Profiles profiles = new Profiles(
            goals,
            preferences,
            notes,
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

    @Test
    void shouldRefuseAChangeOfAnotherRevisionAndOfARemovedRecord() {
        var id = UUID.randomUUID();
        when(notes.findByAccountId(7)).thenReturn(Optional.of(new OwnNote(id, 7, "I am new to Java")));
        assertThatThrownBy(() -> profiles.saveNote(id, new SaveOwnNoteDTO(2, "Other")))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> profiles.saveNote(UUID.randomUUID(), new SaveOwnNoteDTO(1, "Other")))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> profiles.saveNewNote(new AddOwnNoteDTO("Other")))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> profiles.removeNote(id, 2)).isInstanceOf(ResponseStatusException.class);
        verify(notes, never()).saveAndFlush(any());
        verify(notes, never()).delete(any());

        // The goal is gone, so a page that still shows it does not bring it back.
        assertThatThrownBy(() -> profiles.saveGoal(
                        null, id, new SaveLearningGoalDTO(3, LearningGoal.State.ACTIVE, "Review faster", null)))
                .isInstanceOf(ResponseStatusException.class);
        verify(goals, never()).saveAndFlush(any());
    }

    @Test
    void shouldGiveARecreatedRecordAnIdThatNoDeletionNames() {
        var stored = new ArrayList<LearningGoal>();
        when(goals.findByAccountIdOrderByCreatedAtAscIdAsc(7)).thenReturn(stored);
        when(goals.saveAndFlush(any())).thenAnswer(call -> {
            stored.add(call.getArgument(0));
            return call.getArgument(0);
        });
        profiles.saveNewGoal(null, new AddLearningGoalDTO("Review faster", null));
        profiles.saveNewGoal(null, new AddLearningGoalDTO("Review faster", null));
        assertThat(stored).hasSize(1);
        var first = stored.getFirst().getId();
        when(goals.findByIdAndAccountId(first, 7)).thenReturn(Optional.of(stored.getFirst()));
        profiles.removeGoal(first, 1);
        verify(journal).record(first, PrivacyJournalKind.RECORD_DELETED, Map.of("recordId", first));
        stored.clear();
        profiles.saveNewGoal(null, new AddLearningGoalDTO("Review faster", null));
        assertThat(stored)
                .singleElement()
                .satisfies(goal -> assertThat(goal.getId()).isNotEqualTo(first));

        // A restore brings the first goal back beside the second one, and only the first goes again.
        var second = stored.getFirst();
        var restored = new LearningGoal(
                first,
                7,
                LearningGoal.StartedBy.PERSON,
                "Review faster",
                null,
                LearningGoal.State.ACTIVE,
                Instant.EPOCH);
        stored.addFirst(restored);
        removed.deleteAgain(7, Set.of(first));
        verify(goals).deleteAll(List.of(restored));
        assertThat(second.getId()).isNotEqualTo(first);
    }

    @Test
    void shouldConfirmARepeatedRemovalOnlyFromTheJournalAlsoBesideANewerNote() {
        var removed = UUID.randomUUID();
        var newer = new OwnNote(UUID.randomUUID(), 7, "I lead a team now");
        when(notes.findByAccountId(7)).thenReturn(Optional.of(newer));
        when(journal.confirmIfRecorded(
                        removed, PrivacyJournalKind.RECORD_DELETED, Map.<String, Object>of("recordId", removed)))
                .thenReturn(true);
        profiles.removeNote(removed, 1);
        profiles.removeGoal(removed, 1);
        profiles.removePreference(removed);
        var unknown = UUID.randomUUID();
        assertThatThrownBy(() -> profiles.removeNote(unknown, 1)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> profiles.removeGoal(unknown, 1)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> profiles.removePreference(unknown)).isInstanceOf(ResponseStatusException.class);
        verify(notes, never()).delete(any());
        verify(journal, never()).record(any(), any(), any());
    }

    @Test
    void shouldNameEachRecordThatARemovedOneTookIn() {
        var joined = UUID.randomUUID();
        var note = new OwnNote(UUID.randomUUID(), 7, "I am new to Java");
        ReflectionTestUtils.setField(note, "joinedIds", new UUID[] {joined});
        when(notes.findByAccountId(7)).thenReturn(Optional.of(note));
        profiles.removeNote(note.getId(), 1);
        verify(journal)
                .record(
                        note.getId(),
                        PrivacyJournalKind.RECORD_DELETED,
                        Map.of("recordId", note.getId(), "joinedIds", List.of(joined)));
        verify(journal, never()).record(eq(joined), any(), any());
    }

    @Test
    void shouldNotDeleteANoteThatAnOldIdNamesAndConfirmTheOldIdOnlyWithTheWholeDeletion() {
        var old = UUID.randomUUID();
        var note = new OwnNote(UUID.randomUUID(), 7, "I am new to Java");
        ReflectionTestUtils.setField(note, "joinedIds", new UUID[] {old});
        when(notes.findByAccountId(7)).thenReturn(Optional.of(note));
        assertThatThrownBy(() -> profiles.removeNote(old, 1)).isInstanceOf(ResponseStatusException.class);
        verify(notes, never()).delete(any());

        when(journal.confirmIfRecorded(
                        null, PrivacyJournalKind.RECORD_DELETED, Map.<String, Object>of("joinedIds", List.of(old))))
                .thenReturn(true);
        profiles.removeNote(old, 1);
        verify(notes, never()).delete(any());
        verify(journal, never()).record(any(), any(), any());
    }

    @Test
    void shouldDeleteEachRestoredNoteOfADeletionAndLeaveANewerOne() {
        var survivor = UUID.randomUUID();
        var joined = UUID.randomUUID();
        var restored = new OwnNote(joined, 7, "Words from before the merge");
        var newer = new OwnNote(UUID.randomUUID(), 8, "I lead a team now");
        when(notes.findByAccountId(7)).thenReturn(Optional.of(restored));
        when(notes.findByAccountId(8)).thenReturn(Optional.of(newer));
        removed.deleteAgain(7, Set.of(survivor, joined));
        removed.deleteAgain(8, Set.of(survivor, joined));
        verify(notes).delete(restored);
        verify(notes, never()).delete(newer);
    }

    @Test
    void shouldDeleteAForgottenGoalAgainAfterARestoreAndLeaveTheOthers() {
        var forgotten = new LearningGoal(
                UUID.randomUUID(),
                7,
                LearningGoal.StartedBy.PERSON,
                "Review faster",
                null,
                LearningGoal.State.ACTIVE,
                Instant.EPOCH);
        var kept = new LearningGoal(
                UUID.randomUUID(),
                7,
                LearningGoal.StartedBy.PERSON,
                "Write smaller tests",
                null,
                LearningGoal.State.ACTIVE,
                Instant.EPOCH);
        when(goals.findByAccountIdOrderByCreatedAtAscIdAsc(7))
                .thenReturn(List.of(forgotten, kept))
                .thenReturn(List.of(kept));
        removed.deleteAgain(7, Set.of(forgotten.getId()));
        verify(goals).deleteAll(List.of(forgotten));
        removed.deleteAgain(7, Set.of(forgotten.getId()));
        verify(goals).deleteAll(List.of());
        verify(goals, never()).saveAndFlush(any());
    }

    @Test
    void shouldMakeTheGoalOfACallOnceAndNeverAfterThePersonRemovedIt() {
        var made = new ArrayList<LearningGoal>();
        when(goals.saveAndFlush(any())).thenAnswer(call -> {
            LearningGoal saved = call.getArgument(0);
            if (!made.contains(saved)) made.add(saved);
            when(goals.findByIdAndAccountId(saved.getId(), 7)).thenReturn(Optional.of(saved));
            return saved;
        });
        when(goals.findByAccountIdOrderByCreatedAtAscIdAsc(7)).thenReturn(made);
        profiles.saveGoalFromSession(11, 7, null, "call", "Write smaller tests", "active");
        profiles.saveGoalFromSession(11, 7, null, "call", "Write smaller tests", "active");
        assertThat(made).singleElement().satisfies(goal -> {
            assertThat(goal.getStartedBy()).isEqualTo(LearningGoal.StartedBy.HEPHAESTUS);
            assertThat(goal.getRevision()).isEqualTo(1);
        });
        var id = made.getFirst().getId();
        profiles.saveGoalFromSession(11, 7, id, "later call", "Write smaller tests", "reached");
        assertThat(profiles.forSession(11, 7).goals()).singleElement().satisfies(goal -> {
            assertThat(goal.state()).isEqualTo(LearningGoal.State.REACHED);
            assertThat(goal.revision()).isEqualTo(2);
        });
        profiles.saveGoalFromSession(11, 7, id, "last call", "Write smaller tests", "ended");
        assertThat(profiles.forSession(11, 7).goals()).isEmpty();
        assertThat(profiles.read().goals()).hasSize(1);

        made.clear();
        when(goals.findByIdAndAccountId(id, 7)).thenReturn(Optional.empty());
        when(journal.confirmIfRecorded(id, PrivacyJournalKind.RECORD_DELETED, Map.<String, Object>of("recordId", id)))
                .thenReturn(true);
        profiles.saveGoalFromSession(11, 7, null, "call", "Write smaller tests", "active");
        profiles.saveGoalFromSession(11, 7, id, "later call", "Write smaller tests", "active");
        assertThat(made).isEmpty();
    }

    /** A mark of a goal as reached sends only the state. */
    @Test
    void shouldKeepTheWordsAndTheOutcomeWhenOnlyTheStateChanges() {
        var id = UUID.randomUUID();
        var goal = new LearningGoal(
                id,
                7,
                LearningGoal.StartedBy.PERSON,
                "Write smaller tests",
                new LearningGoal.Chosen(1, 21, "Testing"),
                LearningGoal.State.ACTIVE,
                Instant.EPOCH);
        when(goals.findByIdAndAccountId(id, 7)).thenReturn(Optional.of(goal));

        profiles.saveGoal(1L, id, new SaveLearningGoalDTO(1, LearningGoal.State.REACHED, null, null));
        assertThat(goal.getWords()).isEqualTo("Write smaller tests");
        assertThat(goal.getOutcomeId()).isEqualTo(21);
        assertThat(goal.getRevision()).isEqualTo(2);

        // The goal names a competency of another workspace, so this session cannot change it.
        profiles.saveGoalFromSession(11, 7, id, "call", "Write small tests", "active");
        assertThat(goal.getRevision()).isEqualTo(2);

        profiles.saveGoalFromSession(1, 7, id, "call", "Write small tests", "reached");
        profiles.saveGoalFromSession(1, 7, id, "later call", null, "active");
        assertThat(goal.getState()).isEqualTo(LearningGoal.State.ACTIVE);
        assertThat(goal.getWords()).isEqualTo("Write small tests");
        assertThat(goal.getWorkspaceId()).isEqualTo(1);
        assertThat(goal.getOutcomeId()).isEqualTo(21);

        // An empty text is a wish to remove it. One of the two stays.
        profiles.saveGoal(1L, id, new SaveLearningGoalDTO(4, LearningGoal.State.ACTIVE, "", null));
        assertThat(goal.getWords()).isNull();
        assertThatThrownBy(() ->
                        profiles.saveGoal(1L, id, new SaveLearningGoalDTO(5, LearningGoal.State.ACTIVE, null, "")))
                .hasMessageContaining("Write a goal, or choose an outcome.");
        assertThat(goal.getOutcomeId()).isEqualTo(21);
    }

    @Test
    void shouldGiveASessionNoGoalWithACompetencyOfAnotherWorkspace() {
        var unworded = new LearningGoal(
                UUID.randomUUID(),
                7,
                LearningGoal.StartedBy.PERSON,
                null,
                new LearningGoal.Chosen(1, 21, "Testing"),
                LearningGoal.State.ACTIVE,
                Instant.EPOCH);
        var worded = new LearningGoal(
                UUID.randomUUID(),
                7,
                LearningGoal.StartedBy.PERSON,
                "Write smaller tests",
                new LearningGoal.Chosen(1, 22, "Design"),
                LearningGoal.State.ACTIVE,
                Instant.EPOCH);
        when(goals.findByAccountIdOrderByCreatedAtAscIdAsc(7)).thenReturn(List.of(unworded, worded));
        assertThat(profiles.forSession(11, 7).goals()).isEmpty();
        assertThat(profiles.forSession(1, 7).goals())
                .extracting(ProfileDTO.LearningGoalDTO::id)
                .containsExactly(unworded.getId(), worded.getId());
        assertThat(profiles.read().goals()).hasSize(2);
    }

    @Test
    void shouldRefuseANewGoalWithoutWordsFromASession() {
        assertThatThrownBy(() -> profiles.saveGoalFromSession(11, 7, null, "call", null, "active"))
                .isInstanceOf(ResponseStatusException.class);
        verify(goals, never()).saveAndFlush(any());
    }

    @Test
    void shouldKeepOnePreferenceForOneTarget() {
        var id = UUID.randomUUID();
        when(preferences.findByAccountIdOrderById(7))
                .thenReturn(List.of(new FeedbackPreference(id, 7, "practice", "3", "Short")));
        assertThatThrownBy(() -> profiles.savePreference(new SaveFeedbackPreferenceDTO("practice", null, "Long")))
                .isInstanceOf(ResponseStatusException.class);
        profiles.savePreference(new SaveFeedbackPreferenceDTO("practice", "3", "With an example"));
        profiles.savePreferenceFromSession(7, "practice", "3", "call", "Long");
        assertThat(profiles.forSession(11, 7).preferences()).singleElement().satisfies(one -> {
            assertThat(one.id()).isEqualTo(id);
            assertThat(one.words()).isEqualTo("Long");
        });
    }

    @Test
    void shouldChangeNothingWhileTheAccountIsBeingErased() {
        when(removals.holdForAccount(anyLong(), eq(Removals.AccountWrite.RECORD)))
                .thenReturn(false);
        assertThatThrownBy(() -> profiles.savePreferenceFromSession(7, null, null, "call", "Short"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> profiles.savePreference(new SaveFeedbackPreferenceDTO(null, null, "Short")))
                .isInstanceOf(ResponseStatusException.class);
        verify(preferences, never()).saveAndFlush(any());
    }
}
