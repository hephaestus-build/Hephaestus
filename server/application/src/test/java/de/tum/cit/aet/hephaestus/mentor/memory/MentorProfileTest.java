package de.tum.cit.aet.hephaestus.mentor.memory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class MentorProfileTest {
    @Test
    void rejectsWorkspaceMaterialEvenWhenOtherRequestsIgnoreUnknownFields() {
        var mapper = JsonMapper.builder()
                .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .build();
        var body = """
                {"revision":"0","developmentAreas":[],"workPreferences":[],"conversation":"other"}
                """;
        assertThatThrownBy(() -> mapper.readValue(body, MentorProfileDTO.class)).isInstanceOf(JacksonException.class);
    }

    @Test
    void aRecreatedProfileNeverAcceptsTheRevisionOfTheErasedOne() {
        var profile = new MentorProfile(7);
        var areas = new ArrayList<>(List.of("Review examples"));
        var change = new MentorProfileDTO("0", areas, List.of("Short answers"));
        profile.update(change);
        var revision = profile.view().revision();
        areas.clear();
        assertThat(profile.view().developmentAreas()).containsExactly("Review examples");
        var replacement = new MentorProfile(7);
        assertThat(replacement.view()).isEqualTo(MentorProfileDTO.empty());
        replacement.update(change);
        assertThat(replacement.view().revision()).isNotEqualTo(revision);
    }
}
