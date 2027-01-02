package de.tum.cit.aet.hephaestus.context.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.assertArg;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.context.evidence.StepDetails;
import de.tum.cit.aet.hephaestus.context.evidence.WorkTools;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

@Tag("unit")
class StepDetailTest {
    private static final String STEP = "b".repeat(64);
    private final Instant now = Instant.parse("2026-01-01T00:00:00Z");
    private final UUID review = UUID.randomUUID();
    private final UUID run = UUID.randomUUID();
    private final PinnedSources.Access access = new PinnedSources.Access(7, 3, "run", run.toString(), 1, "PERSONAL");
    private final Map<String, ArtifactIndex.Stored> rows = new HashMap<>();
    private final ArtifactIndex index = mock(ArtifactIndex.class);
    private final EvidenceObjects objects = spy(new InMemoryEvidenceObjects());
    private final SourceOperations sources = mock(SourceOperations.class);
    private final PersonDataCopyFence fence = mock(PersonDataCopyFence.class);
    private final WorkTools tools = mock(WorkTools.class);
    private final EvidenceService evidence =
            new EvidenceService(sources, index, objects, fence, Clock.fixed(now, ZoneOffset.UTC), tools);
    private final StepDetails details = new StepDetailService(evidence, index, fence, Clock.fixed(now, ZoneOffset.UTC));
    private JsonNode pin;

    private void put(
            String key, UUID id, Instant expires, String state, @Nullable String version, ArtifactIndex.Metadata data) {
        rows.put(key, new ArtifactIndex.Stored(id, expires, state, version, data, state.equals("ready")));
    }

    private void ready(UUID id, String version) {
        rows.replaceAll((_, row) -> row.id().equals(id)
                ? new ArtifactIndex.Stored(row.id(), row.expiresAt(), "ready", version, row.metadata(), true)
                : row);
    }

    @BeforeEach
    void capture() {
        when(fence.capture()).thenReturn(mock(PersonDataCopyFence.Lease.class));
        when(sources.permits(any(), eq("4"), eq("a"), eq(List.of("origin")))).thenReturn(true);
        when(index.find(eq(7L), anyString())).thenAnswer(i -> Optional.ofNullable(rows.get(i.<String>getArgument(1))));
        when(index.begin(eq(7L), anyString(), any(), any(), any())).thenAnswer(i -> {
            put(i.getArgument(1), i.getArgument(2), i.getArgument(3), "pending", null, i.getArgument(4));
            return true;
        });
        when(index.publish(eq(7L), any(), anyString())).thenAnswer(i -> {
            ready(i.getArgument(1), i.getArgument(2));
            return true;
        });
        var entry = new SourceOperations.Entry(
                "s",
                "a",
                "item/description.md",
                "old",
                null,
                null,
                null,
                List.of(),
                new SourceKind("scm.record"),
                null,
                List.of());
        when(sources.capture(any(), eq("4"), eq("a")))
                .thenReturn(Optional.of(new SourceOperations.Snapshot(
                        "a",
                        now,
                        now.plusSeconds(60),
                        List.of("origin"),
                        List.of(5L),
                        List.of(new SourceOperations.Section("record", "complete", List.of(entry), List.of())),
                        "proof")));
        pin = evidence.pin(new PinnedSources.Access(7, 3, "review", review.toString(), 1, "PERSONAL"), review, 4, "a");
    }

    private void keep(String whole, int part, int parts, String text) {
        details.keepDetail(
                access,
                review,
                run,
                pin,
                new StepDetails.DetailPart(STEP, CanonicalDigest.sha256Hex(whole), part, parts, text));
    }

    private StepDetails.Detail open(String whole) {
        return details.detail(access, review, run, pin, STEP, CanonicalDigest.sha256Hex(whole), access.accountId());
    }

    private List<ArtifactIndex.Stored> details() {
        return rows.values().stream()
                .filter(row -> ArtifactIndex.DETAIL.equals(
                        Objects.requireNonNull(row.metadata()).authority()))
                .toList();
    }

    @Test
    void shouldJoinThePartsAndInheritTheReadersAndTheExpiryOfThePin() {
        keep("one two", 1, 2, "one ");
        assertThat(open("one two")).isEqualTo(new StepDetails.Detail("unavailable", null));
        keep("one two", 2, 2, "two");
        assertThat(open("one two")).isEqualTo(new StepDetails.Detail("available", "one two"));
        assertThat(open("other")).isEqualTo(new StepDetails.Detail("unavailable", null));
        assertThat(details()).hasSize(2).allSatisfy(row -> {
            var metadata = Objects.requireNonNull(row.metadata());
            assertThat(row.expiresAt()).isNull();
            assertThat(metadata.accounts()).containsExactly(3L, 5L);
            assertThat(metadata.dependencies()).containsExactly("origin");
            assertThat(metadata.reviewId()).isEqualTo(review);
        });
    }

    @Test
    void shouldStoreOneObjectWhenTheReplyOfThePutIsLost() {
        doThrow(new IllegalStateException("lost")).when(index).publish(eq(7L), any(), anyString());
        assertThatThrownBy(() -> keep("one", 1, 1, "one")).hasMessage("lost");
        doReturn(true).when(index).publish(eq(7L), any(), anyString());
        keep("one", 1, 1, "one");
        // One write for the pin and one for the detail.
        verify(objects, times(2)).put(anyLong(), any(), any());
        assertThat(details()).hasSize(1);
        assertThatThrownBy(() -> keep("two", 1, 1, "two")).hasMessage("conflict");
    }

    /** The engine asks again after 15 seconds, also when the first request still works. */
    @Test
    void shouldAcceptARepeatedRequestWhenTheOtherOnePublishedTheSameText() {
        doAnswer(i -> {
                    ready(i.getArgument(1), "first");
                    return false;
                })
                .when(index)
                .publish(eq(7L), any(), anyString());

        keep("one", 1, 1, "one");

        assertThat(details())
                .singleElement()
                .satisfies(row -> assertThat(row.version()).isEqualTo("first"));
    }

    @Test
    void shouldRefuseTheTextWhenItWasRemovedBeforeItWasPublished() {
        doAnswer(i -> {
                    rows.replaceAll((_, row) -> row.id().equals(i.getArgument(1))
                            ? new ArtifactIndex.Stored(row.id(), row.expiresAt(), "deleted", null, null, false)
                            : row);
                    return false;
                })
                .when(index)
                .publish(eq(7L), any(), anyString());

        assertThatThrownBy(() -> keep("one", 1, 1, "one")).isInstanceOf(SecurityException.class);
    }

    @Test
    void theFindingKeepsItsPinButTheStepExpiresWithTheTrace() {
        keep("one", 1, 1, "one");
        var id = details().getFirst().id();
        rows.replaceAll((_, row) -> row.id().equals(id)
                ? new ArtifactIndex.Stored(id, null, row.state(), row.version(), row.metadata(), false)
                : row);
        assertThat(open("one")).isEqualTo(new StepDetails.Detail("expired", null));
    }

    @Test
    void shouldNameTheTombstoneAndRefuseToFillItAgain() {
        keep("one", 1, 1, "one");
        for (var state : List.of("expired", "deleted")) {
            rows.replaceAll((_, row) -> row.metadata() == null
                            || ArtifactIndex.DETAIL.equals(row.metadata().authority())
                    ? new ArtifactIndex.Stored(row.id(), row.expiresAt(), state, null, null, false)
                    : row);
            assertThat(open("one")).isEqualTo(new StepDetails.Detail(state, null));
            assertThatThrownBy(() -> keep("one", 1, 1, "one")).hasMessage("gone");
        }
    }

    @Test
    void shouldEndEveryPartOfTheNamedStepOnly() {
        keep("one two", 1, 2, "one ");
        keep("one two", 2, 2, "two");
        var named = rows.entrySet().stream()
                .filter(row -> details().contains(row.getValue()))
                .map(Map.Entry::getKey)
                .toList();
        String other = "c".repeat(64);
        details.keepDetail(access, review, run, pin, new StepDetails.DetailPart(other, other, 1, 1, "kept"));

        details.retireDetails(7, UUID.randomUUID(), List.of(STEP));
        verify(index, never()).retireRequests(anyLong(), any());
        details.retireDetails(7, run, List.of(STEP, "d".repeat(64)));
        verify(index)
                .retireRequests(eq(7L), assertArg(keys -> assertThat(keys).containsExactlyInAnyOrderElementsOf(named)));

        rows.replaceAll((key, row) -> named.contains(key)
                ? new ArtifactIndex.Stored(row.id(), row.expiresAt(), "deleted", null, null, false)
                : row);
        details.retireDetails(7, run, List.of(STEP));
        verify(index, times(1)).retireRequests(anyLong(), any());
        assertThatThrownBy(() -> keep("one two", 2, 2, "two")).hasMessage("gone");
    }

    @Test
    void shouldKeepATextForThePeopleAndSourcesOfTheTextsThatItContinues() {
        var earlier = new StepDetails.KeptDetail(UUID.randomUUID(), STEP);
        var next = new StepDetails.KeptDetail(run, STEP);
        String key = new CanonicalDigest()
                .add("detail")
                .add(earlier.runId().toString())
                .add(STEP)
                .addInt(1)
                .hex();
        var metadata = new ArtifactIndex.Metadata(
                "input", ArtifactIndex.DETAIL, pin, 1, List.of(8L), List.of("other"), UUID.randomUUID());
        put(key, UUID.randomUUID(), now.plusSeconds(30), "ready", "version", metadata);
        String last = "c".repeat(64);
        // The last text names only the text before it, which already carries the people of the first one.
        details.keepDetail(
                access, review, run, pin, new StepDetails.DetailPart(STEP, STEP, 1, 1, "one"), List.of(earlier));
        details.keepDetail(
                access, review, run, pin, new StepDetails.DetailPart(last, last, 1, 1, "two"), List.of(next));

        assertThat(details())
                .hasSize(3)
                .filteredOn(row -> !metadata.equals(row.metadata()))
                .allSatisfy(row -> {
                    var kept = Objects.requireNonNull(row.metadata());
                    assertThat(kept.accounts()).containsExactly(3L, 5L, 8L);
                    assertThat(kept.dependencies()).containsExactly("origin", "other");
                    assertThat(row.expiresAt()).isNull();
                });
    }

    @Test
    void shouldNotPublishATextWhenTheTextThatItContinuesIsGone() {
        keep("one", 1, 1, "one");
        String id = "c".repeat(64);
        var part = new StepDetails.DetailPart(id, id, 1, 1, "two");
        var earlier = List.of(new StepDetails.KeptDetail(run, STEP));
        doAnswer(put -> {
                    // The earlier text is erased while the bucket takes the new one.
                    rows.replaceAll((_, row) -> ArtifactIndex.DETAIL.equals(Objects.requireNonNull(row.metadata())
                                            .authority())
                                    && row.state().equals("ready")
                            ? new ArtifactIndex.Stored(row.id(), row.expiresAt(), "deleted", null, null, false)
                            : row);
                    return put.callRealMethod();
                })
                .when(objects)
                .put(anyLong(), any(), any());

        assertThatThrownBy(() -> details.keepDetail(access, review, run, pin, part, earlier))
                .hasMessage("gone");
        // Once for the pin and once for the earlier text.
        verify(index, times(2)).publish(eq(7L), any(), anyString());
        assertThatThrownBy(() -> details.keepDetail(
                        access, review, run, pin, new StepDetails.DetailPart(id, id, 2, 2, "two"), earlier))
                .hasMessage("gone");
    }

    @Test
    void refusesAViewerWhoLosesAccessToALinkWhileTheBucketAnswers() {
        var input = UUID.randomUUID();
        when(index.opened(7, "TRACE", review)).thenReturn(List.of(input));
        keep("quote", 1, 1, "quote");
        verify(index)
                .addPeopleOf(eq(7L), any(), assertArg(ids -> assertThat(ids).contains(input)));
        doAnswer(_ -> null)
                .doThrow(new SecurityException())
                .when(tools)
                .requireVisible(access, review, 4L, new ItemVersion("a", null), 19L, Set.of(input));
        assertThat(details.detail(access, review, run, pin, STEP, CanonicalDigest.sha256Hex("quote"), 19))
                .isEqualTo(new StepDetails.Detail("unavailable", null));
        verify(tools, times(2)).requireVisible(access, review, 4L, new ItemVersion("a", null), 19L, Set.of(input));
    }

    @Test
    void shouldRefuseAnotherRunAndAReaderWhoLostTheSource() {
        var other = UUID.randomUUID();
        assertThatThrownBy(() -> details.keepDetail(
                        access, review, other, pin, new StepDetails.DetailPart(STEP, STEP, 1, 1, "one")))
                .isInstanceOf(SecurityException.class);
        keep("one", 1, 1, "one");
        when(sources.permits(any(), any(), any(), any())).thenReturn(false);
        assertThat(open("one")).isEqualTo(new StepDetails.Detail("unavailable", null));
        assertThatThrownBy(() -> keep("one", 1, 1, "one")).isInstanceOf(SecurityException.class);
        verify(objects, times(0)).get(anyLong(), any(), anyString(), anyInt());
    }
}
