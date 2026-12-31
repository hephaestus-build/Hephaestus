package de.tum.cit.aet.hephaestus.work.scm.context;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest;
import de.tum.cit.aet.hephaestus.work.evidence.capture.ConversationContextRequest.Access;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Activity;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.GivenReview;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Reader;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.Work;
import de.tum.cit.aet.hephaestus.work.spi.ToolOwnWork.WrittenComment;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class ActivityContentSourceTest extends BaseUnitTest {

    private static final Instant NOW = Instant.parse("2026-10-14T10:00:00Z");

    private final ToolOwnWork tool = mock(ToolOwnWork.class);
    private final ScmConversationWorkQuery work = mock(ScmConversationWorkQuery.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private ActivityContentSource source;

    @BeforeEach
    void setUp() {
        when(tool.tools()).thenReturn(Set.of(IntegrationKind.GITHUB));
        source = new ActivityContentSource(new OwnWork(List.of(tool)), work, mapper, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void shouldSayTheActivityIsUnknownAndListNothingWhenTheAccountIsNotLinked() {
        when(work.actors(1L, 2L)).thenReturn(List.of(new Reader(5L, IntegrationKind.GITHUB, List.of(), Map.of())));

        JsonNode payload = source.buildPayload(1L, 2L);

        assertThat(payload.path("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(payload.path("reason").asString()).contains("no linked identity");
        assertThat(payload.has("pullRequests")).isFalse();
        assertThat(payload.has("reviewsGiven")).isFalse();
        assertThat(payload.has("commits")).isFalse();
    }

    @Test
    void shouldDropWordsThenTheOldestRowsOfTheLongestListAndNameWhatItLeftOut() {
        when(work.actors(1L, 2L)).thenReturn(List.of(new Reader(5L, IntegrationKind.GITHUB, List.of(200L), Map.of())));
        List<GivenReview> reviews = IntStream.range(0, 30)
                .mapToObj(i -> {
                    Work on = pullRequest(100 + i);
                    return new GivenReview(
                            on, "COMMENTED", NOW.minusSeconds(60), on.url() + "#review", "R".repeat(400));
                })
                .toList();
        List<WrittenComment> comments = IntStream.range(0, 30)
                .mapToObj(i -> {
                    Work on = pullRequest(200 + i);
                    return new WrittenComment(on, null, NOW.minusSeconds(60), on.url() + "#comment", "C".repeat(400));
                })
                .toList();
        when(tool.activity(eq(1L), any(Reader.class), any(Instant.class), anyInt(), anyInt()))
                .thenReturn(new Activity(List.of(), List.of(), reviews, comments, List.of(), List.of()));

        JsonNode payload = source.buildPayload(1L, 2L);

        assertThat(mapper.writeValueAsString(payload).length()).isLessThanOrEqualTo(ActivityContentSource.MAX_CHARS);
        assertThat(payload.path("reviewsGiven").valueStream()).allSatisfy(row -> {
            assertThat(row.has("words")).isFalse();
            assertThat(row.path("wordsNotLoaded").asBoolean()).isTrue();
        });
        JsonNode omitted = payload.path("omittedForSize");
        assertThat(payload.path("reviewsGiven").size()
                        + omitted.path("reviewsGiven").asInt())
                .isEqualTo(30);
        assertThat(payload.path("comments").size() + omitted.path("comments").asInt())
                .isEqualTo(30);
        assertThat(omitted.path("reviewsGiven").asInt()
                        + omitted.path("comments").asInt())
                .isPositive();
        assertThat(payload.path("reviewsGiven")
                        .get(0)
                        .path("pullRequest")
                        .path("number")
                        .asInt())
                .as("the newest rows stay")
                .isEqualTo(100);
        var sources = mock(ConversationContextRequest.Sources.class);
        source.contribute(
                new ConversationContextRequest(1L, 2L, UUID.randomUUID(), null, Access.FULL, sources), new HashMap<>());
        var shown = payload.findValues("sourceId").stream()
                .map(JsonNode::asLong)
                .distinct()
                .toList();
        assertThat(shown).hasSizeGreaterThan(1).contains(100L);
        shown.forEach(item -> verify(sources, atLeastOnce()).scmItem(item, ActivityContentSource.OUTPUT_KEY));
    }

    @Test
    void shouldSayActivityIsUnavailableWithoutAConnectedInstance() {
        when(work.actors(1L, 2L)).thenReturn(List.of());

        JsonNode payload = source.buildPayload(1L, 2L);

        assertThat(payload.path("status").asString()).isEqualTo("UNAVAILABLE");
        assertThat(payload.has("pullRequests")).isFalse();
        verify(tool, never()).activity(anyLong(), any(), any(), anyInt(), anyInt());
    }

    private static Work pullRequest(int number) {
        return new Work(
                number,
                true,
                number,
                "T".repeat(1_000),
                "https://github.com/course/intro/pull/" + number,
                42L,
                "course/intro",
                "OPEN",
                false,
                false,
                null,
                null,
                null,
                null,
                null,
                true);
    }
}
