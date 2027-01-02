package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.reviews.checks.spi.NotReadLine;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class NotReadLinesTest {
    @Test
    void aPageWithAContinuationIsNotAnOmission() {
        var closure = JsonMapper.shared().readTree("""
          {"coverage":[{"receipts":[{"status":"partial","cursor":"25","omitted":[{"reason":"INCOMPLETE"}]},
                                   {"status":"complete"}]}]}
          """);
        assertThat(NotReadLine.from(closure)).isNull();
        assertThat(NotReadLine.from(JsonMapper.shared().readTree("""
          {"coverage":[{"receipts":[{"status":"unavailable","omitted":[{"reason":"UNAVAILABLE"}]}]}]}
          """))).isEqualTo("Part of the work was not read.");
    }

    @Test
    void aListOfEventsLeavesOutNoPartOfTheWorkUnlessNobodyCouldReadIt() {
        var closure = """
          {"coverage":[{"receipts":[{"status":"%s","query":{"op":"history"},"omitted":[{"reason":"%s"}]}]}]}
          """;
        assertThat(NotReadLine.from(JsonMapper.shared().readTree(closure.formatted("partial", "INCOMPLETE"))))
                .isNull();
        assertThat(NotReadLine.from(JsonMapper.shared().readTree(closure.formatted("withheld", "WITHHELD"))))
                .isEqualTo("Part of the work was not read.");
    }
}
