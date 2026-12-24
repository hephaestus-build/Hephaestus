package de.tum.cit.aet.hephaestus.workspaces.project.dto;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** What a member may send as a decision. The JSON is as the server gets it: a client library may refuse to write it. */
class RecordTeamDecisionRequestDTOTest extends BaseUnitTest {
    private static ValidatorFactory validation;
    private static Validator validator;

    @BeforeAll
    static void open() {
        validation = Validation.buildDefaultValidatorFactory();
        validator = validation.getValidator();
    }

    @AfterAll
    static void close() {
        validation.close();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "  ",
                "a\\u0000b",
                "\\u2003\\u2003",
                "\\u200B",
                "\\u200D\\u200D",
                "\\uFEFF",
                "\\u001C",
                "\\uD800",
                "a\\uD800b",
                "\\u2800",
                "\\u115F",
                "\\u1160",
                "\\u3164",
                "\\uFFA0",
                "\\uFE0F",
                "\\uFE0E\\uFE0F",
                "\\uDB40\\uDD00",
                "\\u180B",
                "\\u180C",
                "\\u180D",
                "\\u180F",
                "\\u034F"
            })
    void shouldRefuseANoteThatShowsNothingOrThatStorageWouldChange(String escapedNote) {
        assertThat(refused("\"" + escapedNote + "\"")).isNotEmpty().containsOnly("note");
    }

    @ParameterizedTest
    @ValueSource(strings = {"true", "123", "{}", "[\"a\"]"})
    void shouldRefuseANoteThatIsNotAJsonString(String note) {
        assertThatThrownBy(() -> read("\"OPEN\"", note)).isInstanceOf(JacksonException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"MAYBE\"", "1", "\"1\"", "\"open\""})
    void shouldRefuseAStateThatHasNoPublishedName(String state) {
        assertThatThrownBy(() -> read(state, "null")).isInstanceOf(JacksonException.class);
    }

    // A heart with its emoji variation selector, a thumbs-up with a joiner, and a person and a laptop joined as one.
    @ParameterizedTest
    @ValueSource(strings = {"\u2764\uFE0F", "\uD83D\uDC4D\u200D ok", "\uD83D\uDC69\u200D\uD83D\uDCBB"})
    void shouldTakeANoteWithAVisibleCharacterBesideAnIgnorableOneAsSent(String note) {
        assertThat(read("\"OPEN\"", "\"" + note + "\"").note()).isEqualTo(note);
        assertThat(refused("\"" + note + "\"")).isEmpty();
    }

    private static Stream<String> refused(String note) {
        return validator.validate(read("\"OPEN\"", note)).stream()
                .map(violation -> violation.getPropertyPath().toString());
    }

    private static RecordTeamDecisionRequestDTO read(String state, String note) {
        return JsonMapper.shared()
                .readValue(
                        "{\"problemId\":\"" + UUID.randomUUID() + "\",\"state\":" + state + ",\"note\":" + note + "}",
                        RecordTeamDecisionRequestDTO.class);
    }
}
