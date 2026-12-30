package de.tum.cit.aet.hephaestus.mentor.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ExportSources;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataErasureAudit;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.mentor.memory.SaveMentorProfileDTO.SaveFeedbackPreferenceDTO;
import de.tum.cit.aet.hephaestus.mentor.memory.SaveMentorProfileDTO.SaveLearningGoalDTO;
import de.tum.cit.aet.hephaestus.mentor.memory.SaveMentorProfileDTO.SaveOwnNoteDTO;
import java.time.Clock;
import java.time.Instant;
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
import org.springframework.web.server.ResponseStatusException;

@Tag("unit")
class MentorProfilesTest {
    private final LearningGoalRepository goals = mock(LearningGoalRepository.class);
    private final FeedbackPreferenceRepository preferences = mock(FeedbackPreferenceRepository.class);
    private final OwnNoteRepository notes = mock(OwnNoteRepository.class);
    private final OwnerScope owners = mock(OwnerScope.class);
    private final Removals removals = mock(Removals.class);
    private final PrivacyJournal journal = mock(PrivacyJournal.class);
    private final MentorProfiles profiles = new MentorProfiles(
            goals,
            preferences,
            notes,
            mock(ExportSources.class),
            owners,
            removals,
            journal,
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
        assertThatThrownBy(() -> profiles.removeNote(id, 2)).isInstanceOf(ResponseStatusException.class);
        verify(notes, never()).saveAndFlush(any());
        verify(notes, never()).delete(any());

        // The goal is gone, so a page that still shows it does not bring it back.
        when(goals.findByIdAndAccountId(id, 7)).thenReturn(Optional.empty());
        assertThatThrownBy(() ->
                        profiles.saveGoal(id, new SaveLearningGoalDTO(3, "Review faster", LearningGoal.State.ACTIVE)))
                .isInstanceOf(ResponseStatusException.class);
        verify(goals, never()).saveAndFlush(any());
    }

    @Test
    void shouldRecordEachDeletionSoThatARestoreRepeatsIt() {
        var id = UUID.randomUUID();
        when(notes.findByAccountId(7)).thenReturn(Optional.of(new OwnNote(id, 7, "I am new to Java")));
        profiles.removeNote(id, 1);
        profiles.removeNote(UUID.randomUUID(), 1);
        verify(journal).record(id, PrivacyJournalKind.RECORD_DELETED, Map.of("recordId", id));
    }

    @Test
    void shouldDeleteAForgottenGoalAgainAfterARestoreAndLeaveTheOthers() {
        var forgotten = new LearningGoal(
                UUID.randomUUID(),
                7,
                LearningGoal.StartedBy.PERSON,
                "Review faster",
                LearningGoal.State.ACTIVE,
                Instant.EPOCH);
        var kept = new LearningGoal(
                UUID.randomUUID(),
                7,
                LearningGoal.StartedBy.PERSON,
                "Write smaller tests",
                LearningGoal.State.ACTIVE,
                Instant.EPOCH);
        when(goals.findByAccountIdOrderByCreatedAtAscIdAsc(7))
                .thenReturn(List.of(forgotten, kept))
                .thenReturn(List.of(kept));
        profiles.deleteAgain(7, Set.of(forgotten.getId()));
        verify(goals).deleteAll(List.of(forgotten));
        profiles.deleteAgain(7, Set.of(forgotten.getId()));
        verify(goals).deleteAll(List.of());
        verify(goals, never()).saveAndFlush(any());
    }

    @Test
    void shouldFindTheGoalThatARepeatedCallOfTheMentorMade() {
        when(goals.saveAndFlush(any())).thenAnswer(call -> {
            LearningGoal saved = call.getArgument(0);
            when(goals.findByAccountIdOrderByCreatedAtAscIdAsc(7)).thenReturn(List.of(saved));
            return saved;
        });
        profiles.mentorSetsGoal(7, "tests", "call", "Write smaller tests", "active");
        var made = profiles.forSession(7).goals().getFirst();
        assertThat(made.startedBy()).isEqualTo(LearningGoal.StartedBy.MENTOR);
        profiles.mentorSetsGoal(7, "tests", "call", "Write smaller tests", "active");
        assertThat(profiles.forSession(7).goals()).containsExactly(made);
        profiles.mentorSetsGoal(7, made.id().toString(), "later call", "Write smaller tests", "reached");
        assertThat(profiles.forSession(7).goals()).singleElement().satisfies(goal -> {
            assertThat(goal.id()).isEqualTo(made.id());
            assertThat(goal.state()).isEqualTo(LearningGoal.State.REACHED);
            assertThat(goal.revision()).isEqualTo(2);
        });
    }

    @Test
    void shouldKeepOnePreferenceForOneTarget() {
        var id = UUID.randomUUID();
        when(preferences.findByAccountIdOrderById(7))
                .thenReturn(List.of(new FeedbackPreference(id, 7, "practice", "3", "Short")));
        assertThatThrownBy(() -> profiles.savePreference(
                        UUID.randomUUID(), new SaveFeedbackPreferenceDTO("practice", "3", "Long")))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> profiles.savePreference(id, new SaveFeedbackPreferenceDTO(null, null, "Long")))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> profiles.savePreference(id, new SaveFeedbackPreferenceDTO("practice", null, "Long")))
                .isInstanceOf(ResponseStatusException.class);
        profiles.mentorSetsPreference(7, "practice", "3", "Long");
        assertThat(profiles.forSession(7).preferences()).singleElement().satisfies(one -> {
            assertThat(one.id()).isEqualTo(id);
            assertThat(one.words()).isEqualTo("Long");
        });
    }

    @Test
    void shouldChangeNothingWhileTheAccountIsBeingErased() {
        when(removals.holdForAccount(anyLong(), eq(Removals.AccountWrite.RECORD)))
                .thenReturn(false);
        assertThatThrownBy(() -> profiles.mentorSetsPreference(7, null, null, "Short"))
                .isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() ->
                        profiles.savePreference(UUID.randomUUID(), new SaveFeedbackPreferenceDTO(null, null, "Short")))
                .isInstanceOf(ResponseStatusException.class);
        verify(preferences, never()).saveAndFlush(any());
    }
}
