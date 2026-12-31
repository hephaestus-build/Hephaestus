package de.tum.cit.aet.hephaestus.work.activity.overview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.util.UriComponentsBuilder;

@Tag("unit")
class WorkItemQueryTest {
    static WorkItemQuery query(String text) {
        return WorkItemQuery.parse(
                UriComponentsBuilder.fromUriString("?" + text).build().getQueryParams(), Set.of("by"));
    }

    @Test
    void shouldGiveOneTextToOneQuestionThatTheListTakesUnchanged() {
        var asked = query("type=slack.thread&type=github.pull_request&of=items&person=a%2Eb&by=type");

        assertThat(asked.text()).isEqualTo("person=a%252Eb&type=github.pull_request&type=slack.thread");
        assertThat(query("type=github.pull_request&type=slack.thread&type=slack.thread")
                        .text())
                .isEqualTo("type=github.pull_request&type=slack.thread");
        assertThat(query("tool=GITHUB&tool=github").text()).isEqualTo("tool=github");
        var active = query("of=activity&from=2026-12-01&to=2026-12-08&person=me");
        assertThat(query(active.text())).isEqualTo(active);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "owner=1",
                "place=github.repository.1",
                "of=activity&from=2026-12-01&to=2026-12-08&tool=",
                "q=",
                "q=one&q=two",
                "of=activity&from=2026-12-01&to=2026-12-08&q=route",
                "team=7",
                "status=waiting",
                "status=",
                "role=participant&person=me",
                "role=author&role=reviewer",
                "connection=connection:7",
                "from=2026-12-01",
                "to=2026-12-01",
                "from=2026-12-02&to=2026-12-01",
                "from=yesterday&to=2026-12-01",
                "of=everything",
                "of=activity",
                "of=activity&from=2024-12-01&to=2026-12-01",
                "of=activity&from=2026-12-01&to=2026-12-08&status=open",
                "of=activity&from=2026-12-01&to=2026-12-08&repository=7"
            })
    void shouldRefuseWhatItCannotAnswer(String text) {
        assertThatThrownBy(() -> query(text)).isInstanceOf(InvalidInputException.class);
    }
}
