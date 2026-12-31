package de.tum.cit.aet.hephaestus.practices.version;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class PracticeReadsTest extends BaseUnitTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void shouldKeepChangedFileExtensionsInSortedOrder() {
        var reads = json.readValue("{\"sources\":[],\"extensions\":[\".java\",\".TS\"]}", PracticeReads.class);
        assertThat(json.writeValueAsString(reads)).isEqualTo("{\"sources\":[],\"extensions\":[\".TS\",\".java\"]}");
        assertThat(json.readValue("{\"sources\":[]}", PracticeReads.class)).isEqualTo(new PracticeReads(List.of()));
        assertThat(json.writeValueAsString(new PracticeReads(List.of()))).isEqualTo("{\"sources\":[]}");
    }

    @Test
    void shouldRejectInvalidFileExtensions() {
        for (String invalid : List.of(
                "[]",
                "[null]",
                "[\"ts\"]",
                "[\".ts\",\".ts\"]",
                "[\".ts\",\"*.java\"]",
                "{}",
                "[1]",
                "[\".a/b\"]",
                "[\"." + "a".repeat(508) + "\"]")) {
            assertThatThrownBy(() ->
                            json.readValue("{\"sources\":[],\"extensions\":" + invalid + "}", PracticeReads.class))
                    .as(invalid)
                    .isInstanceOf(RuntimeException.class);
        }
    }
}
