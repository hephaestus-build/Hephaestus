package de.tum.cit.aet.hephaestus.reviews.history.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.RunEventDTO;
import de.tum.cit.aet.hephaestus.reviews.runs.RunHistory;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class ListRunEventsToolTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final long WORKSPACE = 10L;
    private static final long ACCOUNT = 20L;

    @Test
    void shouldContinueALargeRunEventPageAtTheSamePosition() {
        var access = mock(RunToolAccess.class);
        var history = mock(RunHistory.class);
        var reader = RunHistory.Reader.of(WORKSPACE, PersonActFixture.self(ACCOUNT), false, () -> false);
        when(access.reader()).thenReturn(reader);
        var run = UUID.randomUUID();
        var event = new RunEventDTO(
                2,
                "expected",
                null,
                List.of("check"),
                null,
                null,
                null,
                null,
                null,
                null,
                Collections.nCopies(600, UUID.randomUUID().toString()),
                null,
                List.of(),
                null,
                null,
                List.of(),
                null);
        when(history.events(reader, run, "1", 50)).thenReturn(new CursorPageDTO<>(List.of(event), "2"));
        var tool = new ListRunEventsTool(history, access, JSON);
        var first = JSON.valueToTree(
                tool.call(Map.of("run", run.toString(), "after", "1")).structuredContent());
        var next = first.required("nextCursor").asString();
        var second = JSON.valueToTree(tool.call(Map.of("run", run.toString(), "after", "1", "cursor", next))
                .structuredContent());
        assertThat(second.required("json").asString()).isNotBlank();
        verify(history, times(2)).events(reader, run, "1", 50);
    }
}
