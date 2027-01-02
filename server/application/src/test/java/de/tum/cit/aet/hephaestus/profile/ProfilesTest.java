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
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataErasureAudit;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.AddOwnNoteDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.SaveFeedbackPreferenceDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileChanges.SaveOwnNoteDTO;
import de.tum.cit.aet.hephaestus.profile.preferences.FeedbackPreference;
import de.tum.cit.aet.hephaestus.profile.preferences.FeedbackPreferenceRepository;
import de.tum.cit.aet.hephaestus.profile.privacy.ProfileRemovalAdapter;
import de.tum.cit.aet.hephaestus.profile.reflections.OwnNote;
import de.tum.cit.aet.hephaestus.profile.reflections.OwnNoteRepository;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

@Tag("unit")
class ProfilesTest {
    private final FeedbackPreferenceRepository preferences = mock(FeedbackPreferenceRepository.class);
    private final LearningEntries learning = mock(LearningEntries.class);
    private final OwnNoteRepository notes = mock(OwnNoteRepository.class);
    private final OwnerScope owners = mock(OwnerScope.class);
    private final Removals removals = mock(Removals.class);
    private final PrivacyJournal journal = mock(PrivacyJournal.class);
    private final ProfileRemovalAdapter removed = new ProfileRemovalAdapter(preferences, notes, owners, journal);
    private final Profiles profiles =
            new Profiles(preferences, learning, notes, owners, removals, removed, mock(PersonDataErasureAudit.class));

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
        refusedAsChanged(() -> profiles.saveNote(id, new SaveOwnNoteDTO(2, "Other")));
        refusedAsChanged(() -> profiles.saveNote(UUID.randomUUID(), new SaveOwnNoteDTO(1, "Other")));
        refusedAsChanged(() -> profiles.saveNewNote(new AddOwnNoteDTO("Other")));
        refusedAsChanged(() -> profiles.removeNote(id, 2));
        verify(notes, never()).saveAndFlush(any());
        verify(notes, never()).delete(any());
    }

    private static void refusedAsChanged(ThrowingCallable change) {
        assertThatThrownBy(change)
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        failure -> assertThat(failure.getStatusCode()).isEqualTo(HttpStatus.CONFLICT));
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
        profiles.removePreference(removed);
        var unknown = UUID.randomUUID();
        assertThatThrownBy(() -> profiles.removeNote(unknown, 1)).isInstanceOf(ResponseStatusException.class);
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
    void shouldKeepOnePreferenceForOneTarget() {
        var id = UUID.randomUUID();
        when(preferences.findByAccountIdOrderById(7))
                .thenReturn(List.of(new FeedbackPreference(id, 7, "practice", "3", "Short")));
        assertThatThrownBy(() -> profiles.savePreference(new SaveFeedbackPreferenceDTO("practice", null, "Long")))
                .isInstanceOf(ResponseStatusException.class);
        profiles.savePreference(new SaveFeedbackPreferenceDTO("practice", "3", "With an example"));
        profiles.savePreferenceFromSession(7, "practice", "3", "call", "Long");
        assertThat(profiles.forSession(7).preferences()).singleElement().satisfies(one -> {
            assertThat(one.id()).isEqualTo(id);
            assertThat(one.words()).isEqualTo("Long");
        });
    }

    @Test
    void shouldRefuseATextThatIsTooLongFromThePageAndFromASession() {
        var longest = "a".repeat(Profiles.MAX_TEXT);
        var tooLong = longest + "a";
        profiles.savePreference(new SaveFeedbackPreferenceDTO(null, null, longest));
        verify(preferences).saveAndFlush(any());

        for (ThrowingCallable refused : List.<ThrowingCallable>of(
                () -> profiles.savePreference(new SaveFeedbackPreferenceDTO(null, null, tooLong)),
                () -> profiles.savePreference(new SaveFeedbackPreferenceDTO("item", tooLong, "Short")),
                () -> profiles.savePreferenceFromSession(7, null, null, "call", tooLong),
                () -> profiles.saveNewNote(new AddOwnNoteDTO(tooLong)),
                () -> profiles.saveNote(UUID.randomUUID(), new SaveOwnNoteDTO(1, tooLong))))
            assertThatThrownBy(refused)
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            refusal -> assertThat(refusal.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST));
        verify(preferences).saveAndFlush(any());
        verify(notes, never()).saveAndFlush(any());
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
