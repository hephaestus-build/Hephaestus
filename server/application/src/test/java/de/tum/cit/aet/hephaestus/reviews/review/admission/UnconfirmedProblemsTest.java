package de.tum.cit.aet.hephaestus.reviews.review.admission;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class UnconfirmedProblemsTest extends BaseUnitTest {

    @Test
    void shouldFindTheSameMarkersWhenTheRunnerRefusesAndAdmissionWithholds() throws IOException {
        String runner = Files.readString(Path.of("src/main/resources/agent/pi-session-reads.ts"));

        assertThat(markers(runner, "UNCONFIRMED_SUMMARY_MARKERS"))
                .containsExactlyElementsOf(UnconfirmedProblems.SUMMARY_MARKERS);
        assertThat(markers(runner, "UNREAD_PART_MARKERS"))
                .containsExactlyElementsOf(UnconfirmedProblems.UNREAD_MARKERS);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("vectors")
    void shouldTellAnUnreadPartFromADefectAsTheRunnerDoes(String name, JsonNode vector) {
        assertThat(UnconfirmedProblems.clause(
                                vector.path("summary").asString(),
                                vector.path("explanation").asString())
                        != null)
                .as(name)
                .isEqualTo(vector.path("unconfirmed").asBoolean());
    }

    @Test
    void shouldQuoteOnlyTheClauseThatStatesTheUnreadPart() {
        assertThat(UnconfirmedProblems.clause(
                        "Vantree waits per page; the limit is unverified for 12 of 40 connectors",
                        "The 12 remaining transports were not read."))
                .isEqualTo("the limit is unverified for 12 of 40 connectors");
    }

    private static List<String> markers(String runner, String name) {
        var block = Pattern.compile("export const " + name + " = \\[(.*?)\\n];", Pattern.DOTALL)
                .matcher(runner);
        assertThat(block.find()).as("pi-session-reads.ts declares " + name).isTrue();
        return Pattern.compile("String\\.raw`([^`]*)`")
                .matcher(block.group(1))
                .results()
                .map(marker -> marker.group(1))
                .toList();
    }

    private static Stream<Arguments> vectors() throws IOException {
        var vectors = new JsonMapper().readTree(Path.of("src/test/resources/agent/unconfirmed-problem-vectors.json"));
        assertThat(vectors).isNotEmpty();
        return StreamSupport.stream(vectors.spliterator(), false)
                .map(vector -> Arguments.of(vector.path("name").asString(), vector));
    }
}
