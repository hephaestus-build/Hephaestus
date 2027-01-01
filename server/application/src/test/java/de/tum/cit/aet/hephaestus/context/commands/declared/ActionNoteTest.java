package de.tum.cit.aet.hephaestus.context.commands.declared;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

class ActionNoteTest extends BaseUnitTest {
    private final JsonMapper mapper = JsonMapper.builder().build();

    @Test
    void shouldReadANoteOnARangeAndANoteOnAFile() {
        assertThat(ActionNote.read(mapper, """
                [{"path":"a/B.java","start":3,"line":5,"side":"OLD","text":"Close it."},
                 {"path":"README.md","text":"Say how to run it."}]"""))
                .containsExactly(
                        new ActionNote("a/B.java", 3, 5, ActionNote.Side.OLD, "Close it."),
                        new ActionNote("README.md", null, null, null, "Say how to run it."));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "not json",
                "{}",
                "[]",
                "[1]",
                "[{\"path\":\"a\"}]",
                "[{\"text\":\"t\"}]",
                "[{\"path\":7,\"text\":\"t\"}]",
                "[{\"path\":\"a\\nb\",\"text\":\"t\"}]",
                "[{\"path\":\"a\",\"text\":\" \"}]",
                "[{\"path\":\"a\",\"text\":\"t\",\"severity\":\"high\"}]",
                "[{\"path\":\"a\",\"text\":\"t\",\"line\":3}]",
                "[{\"path\":\"a\",\"text\":\"t\",\"side\":\"NEW\"}]",
                "[{\"path\":\"a\",\"text\":\"t\",\"start\":3}]",
                "[{\"path\":\"a\",\"text\":\"t\",\"line\":0,\"side\":\"NEW\"}]",
                "[{\"path\":\"a\",\"text\":\"t\",\"line\":2.5,\"side\":\"NEW\"}]",
                "[{\"path\":\"a\",\"text\":\"t\",\"line\":\"3\",\"side\":\"NEW\"}]",
                "[{\"path\":\"a\",\"text\":\"t\",\"line\":3,\"side\":\"MID\"}]",
                "[{\"path\":\"a\",\"text\":\"t\",\"line\":3,\"start\":4,\"side\":\"NEW\"}]"
            })
    void shouldRefuseWhatIsNoListOfNotes(String json) {
        assertThatThrownBy(() -> ActionNote.read(mapper, json)).isInstanceOf(ActionNote.Malformed.class);
    }

    @Test
    void shouldRefuseTooManyNotesAndATooLongText() {
        String note = "{\"path\":\"a\",\"text\":\"t\"}";
        String most = String.join(",", Collections.nCopies(ActionNote.MOST, note));
        assertThat(ActionNote.read(mapper, "[" + most + "]")).hasSize(ActionNote.MOST);
        assertThatThrownBy(() -> ActionNote.read(mapper, "[" + most + "," + note + "]"))
                .isInstanceOf(ActionNote.Malformed.class);
        String longText = "x".repeat(ActionNote.MAX_TEXT_LENGTH + 1);
        assertThatThrownBy(() -> ActionNote.read(mapper, "[{\"path\":\"a\",\"text\":\"" + longText + "\"}]"))
                .isInstanceOf(ActionNote.Malformed.class);
    }
}
