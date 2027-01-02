package de.tum.cit.aet.hephaestus.mentoring.sessions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.learning.LearningType;
import de.tum.cit.aet.hephaestus.mentoring.conversations.ConversationAddress;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.DataHandlingTier;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.Members;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingAnswer;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ServingUse;
import de.tum.cit.aet.hephaestus.profile.ProfileDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileDTO.FeedbackPreferenceDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileDTO.LearningGoalDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileDTO.LearningGoalOutcomeDTO;
import de.tum.cit.aet.hephaestus.profile.ProfileDTO.OwnNoteDTO;
import de.tum.cit.aet.hephaestus.profile.Profiles;
import de.tum.cit.aet.hephaestus.profile.goals.LearningGoal;
import de.tum.cit.aet.hephaestus.profile.preferences.FeedbackPreferenceOnItem;
import java.time.Clock;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class SessionProfileTest {
    private final JsonMapper json = new JsonMapper();
    private final Profiles profiles = mock(Profiles.class);
    private final Members members = mock(Members.class);
    private final Workspaces workspaces = mock(Workspaces.class);
    private final SessionProfile profile = new SessionProfile(
            profiles,
            members,
            Clock.systemUTC(),
            new ConversationAddress(workspaces, slug -> "https://heph.example/w/" + slug));

    @BeforeEach
    void workspace() {
        when(workspaces.find(11))
                .thenReturn(Optional.of(new WorkspaceFacts(11, "acme", "Acme", false, WorkspaceFacts.State.ACTIVE)));
    }

    /** A person who chose no AI, or only models that run in house, chose it for what they wrote in private too. */
    @Test
    void shouldGiveAPreferenceOnlyToAModelThatServesItsPerson() {
        when(profiles.feedbackPreferencesOn(11, 5))
                .thenReturn(List.of(
                        new FeedbackPreferenceOnItem(7, null, "Short"),
                        new FeedbackPreferenceOnItem(7, "Errors", "With an example"),
                        new FeedbackPreferenceOnItem(8, null, "Only in house"),
                        new FeedbackPreferenceOnItem(9, null, "No AI")));
        when(members.mayServe(any())).thenAnswer(call -> {
            Members.Work work = call.getArgument(0);
            assertThat(work.workspaceId()).isEqualTo(11);
            assertThat(work.use()).isEqualTo(ServingUse.PERSONAL_QUESTION);
            long account =
                    ((Members.People) work.audience()).accountIds().iterator().next();
            return switch ((int) account) {
                case 7 -> new ServingAnswer.Go(Set.of(DataHandlingTier.values()));
                case 8 -> new ServingAnswer.Go(Set.of(DataHandlingTier.IN_HOUSE));
                default -> new ServingAnswer.Ended(ServingAnswer.EndReason.NO_AI);
            };
        });
        var other = Arrays.stream(DataHandlingTier.values())
                .filter(tier -> tier != DataHandlingTier.IN_HOUSE)
                .findFirst()
                .orElseThrow();

        var picture = json.createObjectNode();
        profile.addPreferences(11, 5, other, picture);
        assertThat(picture).isEqualTo(json.readTree("""
                {"preferences":[{"person":"7","words":"Short"},
                                {"person":"7","practice":"Errors","words":"With an example"}]}
                """));

        var inHouse = json.createObjectNode();
        profile.addPreferences(11, 5, DataHandlingTier.IN_HOUSE, inHouse);
        assertThat(inHouse.path("preferences"))
                .extracting(one -> one.path("person").asString())
                .containsExactly("7", "7", "8");

        when(profiles.feedbackPreferencesOn(11, 5)).thenReturn(List.of(new FeedbackPreferenceOnItem(9, null, "No AI")));
        var none = json.createObjectNode();
        profile.addPreferences(11, 5, DataHandlingTier.IN_HOUSE, none);
        assertThat(none.isEmpty()).isTrue();
    }

    @Test
    void shouldGiveTheProfileInTheShapeOfTheSessionContract() {
        var words = UUID.randomUUID();
        var competency = UUID.randomUUID();
        when(profiles.forSession(11, 7))
                .thenReturn(new ProfileDTO(
                        List.of(
                                new LearningGoalDTO(
                                        words,
                                        1,
                                        LearningGoal.StartedBy.HEPHAESTUS,
                                        LearningGoal.State.REACHED,
                                        "Write smaller tests",
                                        null,
                                        null,
                                        null),
                                new LearningGoalDTO(
                                        competency,
                                        1,
                                        LearningGoal.StartedBy.PERSON,
                                        LearningGoal.State.ACTIVE,
                                        null,
                                        "Testing",
                                        new LearningGoalOutcomeDTO("testing", LearningType.COMPETENCY, "Testing"),
                                        null)),
                        List.of(
                                new FeedbackPreferenceDTO(UUID.randomUUID(), null, null, "Short replies"),
                                new FeedbackPreferenceDTO(UUID.randomUUID(), "practice", "3", "With an example")),
                        new OwnNoteDTO(UUID.randomUUID(), 2, "I am new to Java")));
        assertThat(json.readTree(profile.read(11, 7).toString()))
                .isEqualTo(json.readTree("""
                {"goals":[{"id":"%s","words":"Write smaller tests","startedBy":"hephaestus","state":"reached"},
                          {"id":"%s","competency":"Testing","startedBy":"person","state":"active"}],
                 "preferences":[{"words":"Short replies","on":"always"},
                                {"words":"With an example","on":{"kind":"practice","id":"3"}}],
                 "note":{"text":"I am new to Java","revision":2},
                 "app":"https://heph.example/w/acme/conversation"}
                """.formatted(words, competency)));
    }

    @Test
    void shouldChangeOnlyWhatTheMentorMayWrite() {
        when(profiles.forSession(11, 7)).thenReturn(new ProfileDTO(List.of(), List.of(), null));
        profile.change(11, 7, "key", json.readTree("""
                {"op":"goal","goal":{"words":"Write smaller tests","state":"active"}}
                """));
        verify(profiles).saveGoalFromSession(11, 7, null, "key", "Write smaller tests", "active");
        var goal = UUID.randomUUID();
        profile.change(11, 7, "key", json.readTree("""
                {"op":"goal","goal":{"id":"%s","words":"Write smaller tests","state":"reached"}}
                """.formatted(goal)));
        verify(profiles).saveGoalFromSession(11, 7, goal, "key", "Write smaller tests", "reached");
        profile.change(11, 7, "key", json.readTree("""
                {"op":"goal","goal":{"id":"%s","state":"ended"}}
                """.formatted(goal)));
        verify(profiles).saveGoalFromSession(11, 7, goal, "key", null, "ended");
        profile.change(11, 7, "key", json.readTree("""
                {"op":"preference","preference":{"words":"Short","on":"always"}}
                """));
        verify(profiles).savePreferenceFromSession(7, null, null, "key", "Short");
        profile.change(11, 7, "key", json.readTree("""
                {"op":"preference","preference":{"words":"","on":{"kind":"practice","id":"3"}},"remove":true}
                """));
        verify(profiles).removePreferenceFromSession(7, "practice", "3");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "{}",
                "{\"op\":\"note\",\"note\":{\"text\":\"Not Hephaestus's to write\"}}",
                "{\"op\":\"goal\",\"goal\":{\"id\":\"tests\",\"words\":\"No ID\",\"state\":\"active\"}}",
                "{\"op\":\"goal\",\"goal\":{\"state\":\"active\"}}",
                "{\"op\":\"goal\",\"goal\":{\"words\":\" \",\"state\":\"active\"}}",
                "{\"op\":\"goal\",\"goal\":{\"words\":\"\\u0000\",\"state\":\"active\"}}",
                "{\"op\":\"preference\",\"preference\":{\"words\":\"Short\"}}",
                "{\"op\":\"preference\",\"preference\":{\"words\":\"Short\",\"on\":\"sometimes\"}}"
            })
    void shouldRefuseAnyOtherChange(String change) {
        assertThatThrownBy(() -> profile.change(11, 7, "key", json.readTree(change)))
                .isInstanceOf(IllegalArgumentException.class);
        verify(profiles, never()).saveGoalFromSession(anyLong(), anyLong(), any(), any(), any(), any());
        verify(profiles, never()).savePreferenceFromSession(anyLong(), any(), any(), any(), any());
    }
}
