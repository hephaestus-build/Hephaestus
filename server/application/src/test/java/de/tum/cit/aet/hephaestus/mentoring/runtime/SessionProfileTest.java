package de.tum.cit.aet.hephaestus.mentoring.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.mentoring.memory.MentorProfileDTO;
import de.tum.cit.aet.hephaestus.mentoring.memory.MentorProfileDTO.FeedbackPreferenceDTO;
import de.tum.cit.aet.hephaestus.mentoring.memory.MentorProfileDTO.OwnNoteDTO;
import de.tum.cit.aet.hephaestus.mentoring.memory.MentorProfiles;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class SessionProfileTest {
    private final JsonMapper json = new JsonMapper();
    private final MentorProfiles profiles = mock(MentorProfiles.class);
    private final SessionProfile profile = new SessionProfile(profiles);

    @Test
    void shouldGiveTheProfileInTheShapeOfTheSessionContract() {
        when(profiles.forSession(7))
                .thenReturn(new MentorProfileDTO(
                        List.of(),
                        List.of(
                                new FeedbackPreferenceDTO(UUID.randomUUID(), null, null, "Short replies"),
                                new FeedbackPreferenceDTO(UUID.randomUUID(), "practice", "3", "With an example")),
                        new OwnNoteDTO(UUID.randomUUID(), 2, "I am new to Java")));
        assertThat(json.readTree(profile.read(7).toString())).isEqualTo(json.readTree("""
                {"goals":[],
                 "preferences":[{"words":"Short replies","on":"always"},
                                {"words":"With an example","on":{"kind":"practice","id":"3"}}],
                 "note":{"text":"I am new to Java","revision":2}}
                """));
    }

    @Test
    void shouldChangeOnlyWhatTheMentorMayWrite() {
        when(profiles.forSession(7)).thenReturn(new MentorProfileDTO(List.of(), List.of(), null));
        profile.change(7, "key", json.readTree("""
                {"op":"goal","goal":{"words":"Write smaller tests","state":"active"}}
                """));
        verify(profiles).mentorSetsGoal(7, null, "key", "Write smaller tests", "active");
        var goal = UUID.randomUUID();
        profile.change(7, "key", json.readTree("""
                {"op":"goal","goal":{"id":"%s","words":"Write smaller tests","state":"reached"}}
                """.formatted(goal)));
        verify(profiles).mentorSetsGoal(7, goal, "key", "Write smaller tests", "reached");
        profile.change(7, "key", json.readTree("""
                {"op":"preference","preference":{"words":"Short","on":"always"}}
                """));
        verify(profiles).mentorSetsPreference(7, null, null, "key", "Short");
        profile.change(7, "key", json.readTree("""
                {"op":"preference","preference":{"words":"","on":{"kind":"practice","id":"3"}},"remove":true}
                """));
        verify(profiles).mentorRemovesPreference(7, "practice", "3");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"op\":\"note\",\"note\":{\"text\":\"Not the Mentor's to write\"}}",
                "{\"op\":\"goal\",\"goal\":{\"id\":\"tests\",\"words\":\"No ID\",\"state\":\"active\"}}",
                "{\"op\":\"goal\",\"goal\":{\"words\":\" \",\"state\":\"active\"}}",
                "{\"op\":\"goal\",\"goal\":{\"words\":\"\\u0000\",\"state\":\"active\"}}",
                "{\"op\":\"preference\",\"preference\":{\"words\":\"Short\"}}",
                "{\"op\":\"preference\",\"preference\":{\"words\":\"Short\",\"on\":\"sometimes\"}}"
            })
    void shouldRefuseAnyOtherChange(String change) {
        assertThatThrownBy(() -> profile.change(7, "key", json.readTree(change)))
                .isInstanceOf(IllegalArgumentException.class);
        verify(profiles, never()).mentorSetsGoal(anyLong(), any(), any(), any(), any());
        verify(profiles, never()).mentorSetsPreference(anyLong(), any(), any(), any(), any());
    }
}
