package de.tum.cit.aet.hephaestus.reviews.runs.checks;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Checks the author's selection before the adapter asks for permission to show the quotes. */
public final class ActivityAnswerAssertions {
    private final ActivityAnswerRepository activity;
    private final long workspace;
    private final List<Long> items;

    public ActivityAnswerAssertions(JdbcClient jdbc, long workspace, long item) {
        activity = new ActivityAnswerRepository(jdbc);
        this.workspace = workspace;
        items = List.of(item);
    }

    public void onlyOwnAnswers(long reader, UUID first, UUID second) {
        assertThat(activity.latest(workspace, reader, items, false))
                .allSatisfy(row -> assertThat(row.people()).containsExactly(reader))
                .extracting(row -> row.check().checkId())
                .containsExactlyInAnyOrder(first, second);
    }

    public void supportedWithoutRun(long reader, String question, String answer) {
        assertThat(activity.latest(workspace, reader, items, false))
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.people()).containsExactly(reader);
                    assertThat(row.check().question()).isEqualTo(question);
                    assertThat(row.check().answer()).isEqualTo(answer);
                    assertThat(row.supported()).isTrue();
                    assertThat(row.run()).isNull();
                });
    }

    public void none(long reader, boolean admin) {
        assertThat(activity.latest(workspace, reader, items, admin)).isEmpty();
    }
}
