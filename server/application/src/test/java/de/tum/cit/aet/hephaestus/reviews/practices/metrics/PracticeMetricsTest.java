package de.tum.cit.aet.hephaestus.reviews.practices.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class PracticeMetricsTest {

    @Test
    void shouldLabelARecordedConstantAndCountAnyOtherTextAsOther() {
        assertThat(PracticeMetrics.constantLabel("EXECUTION_FAILED")).isEqualTo("execution_failed");
        assertThat(PracticeMetrics.constantLabel("consulted_source_unread")).isEqualTo("consulted_source_unread");
        assertThat(PracticeMetrics.constantLabel(null)).isEqualTo("none");
        assertThat(PracticeMetrics.constantLabel("CHECKS_PENDING:42")).isEqualTo("other");
        assertThat(PracticeMetrics.constantLabel("The checks did not settle")).isEqualTo("other");
        assertThat(PracticeMetrics.constantLabel("A".repeat(49))).isEqualTo("other");
    }
}
