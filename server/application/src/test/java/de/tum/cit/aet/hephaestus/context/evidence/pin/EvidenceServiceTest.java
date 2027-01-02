package de.tum.cit.aet.hephaestus.context.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.context.evidence.ReadVersions;
import de.tum.cit.aet.hephaestus.context.evidence.WorkTools;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Tag("unit")
class EvidenceServiceTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final UUID review = UUID.randomUUID();
    private final UUID run = UUID.randomUUID();
    private final PinnedSources.Access owner =
            new PinnedSources.Access(7, 3, "review", review.toString(), 2, "PERSONAL");
    private final PinnedSources.Access reader = new PinnedSources.Access(7, 3, "run", run.toString(), 2, "PERSONAL");
    private final ArtifactIndex index = mock(ArtifactIndex.class);
    private final EvidenceObjects objects = mock(EvidenceObjects.class);
    private final SourceOperations sources = mock(SourceOperations.class);
    private final PersonDataCopyFence fence = mock(PersonDataCopyFence.class);
    private final AtomicReference<Optional<ArtifactIndex.Stored>> stored = new AtomicReference<>(Optional.empty());
    private final HashMap<String, ArtifactIndex.Stored> copies = new HashMap<>();
    private final AtomicReference<byte[]> bytes = new AtomicReference<>(new byte[0]);
    private final Instant now = Instant.parse("2026-01-01T00:00:00Z");
    private final WorkTools tools = mock(WorkTools.class);
    private static final JsonNode RECORD = JSON.readTree("""
            {"item":"4","partType":"text"}
            """);
    private final EvidenceService evidence =
            new EvidenceService(sources, index, objects, fence, Clock.fixed(now, ZoneOffset.UTC), tools);

    private JsonNode capture() {
        prepare(owner);
        return evidence.pin(owner, review, 4, "a");
    }

    private void prepare(PinnedSources.Access access) {
        prepare(access, now.plusSeconds(60));
    }

    private void prepare(PinnedSources.Access access, Instant expires) {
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
        var snapshot = new SourceOperations.Snapshot(
                "a",
                now,
                expires,
                List.of("origin"),
                List.of(3L),
                List.of(new SourceOperations.Section("record", "complete", List.of(entry), List.of())),
                "proof");
        when(fence.capture()).thenReturn(mock(PersonDataCopyFence.Lease.class));
        when(sources.capture(access.authority(), "4", "a")).thenReturn(Optional.of(snapshot));
        when(sources.captureCase(access.authority(), "4", "a")).thenReturn(Optional.of(snapshot));
        when(sources.permits(any(), eq("4"), eq("a"), eq(List.of("origin")))).thenReturn(true);
        when(index.find(eq(7L), anyString())).thenAnswer(call -> {
            String key = call.getArgument(1);
            return EvidenceKeys.request(review, 4).equals(key) ? stored.get() : Optional.ofNullable(copies.get(key));
        });
        when(index.requestFor(eq(7L), any()))
                .thenAnswer(call -> copies.keySet().stream()
                        .filter(key ->
                                Objects.requireNonNull(copies.get(key)).id().equals(call.getArgument(1)))
                        .findFirst());
        when(index.version(eq(7L), anyString()))
                .thenAnswer(call -> copies.values().stream()
                        .filter(row -> Objects.requireNonNull(row.metadata())
                                .pin()
                                .path("identity")
                                .asString("")
                                .equals(call.getArgument(1)))
                        .map(ArtifactIndex.Stored::id)
                        .findFirst());
        when(index.hold(eq(7L), any())).thenReturn(true);
        when(index.begin(eq(7L), anyString(), any(), any(), any())).thenAnswer(call -> {
            var row = new ArtifactIndex.Stored(
                    call.getArgument(2), call.getArgument(3), "ready", "ver", call.getArgument(4), true);
            if (EvidenceKeys.request(review, 4).equals(call.getArgument(1))) stored.set(Optional.of(row));
            else copies.put(call.getArgument(1), row);
            return true;
        });
        when(index.publish(eq(7L), any(), eq("ver"))).thenReturn(true);
        when(objects.put(eq(7L), any(), any())).thenAnswer(call -> {
            bytes.set(call.getArgument(2));
            return "ver";
        });
        when(objects.get(eq(7L), any(), eq("ver"), any(Integer.class))).thenAnswer(_ -> bytes.get());
    }

    @Test
    void shouldReopenTheVersionOfAnAutomaticReviewWithoutCopyingItsContent() {
        var automatic = new PinnedSources.Access(7, 0, "review", review.toString(), 2, "PERSONAL");
        prepare(automatic);
        var snapshot =
                new SourceOperations.Snapshot("a", now, Instant.MAX, List.of("origin"), List.of(), List.of(), "proof");
        when(sources.capture(automatic.authority(), "4", "a")).thenReturn(Optional.of(snapshot));
        var pin = evidence.pin(automatic, review, 4, "a");
        assertThat(evidence.pin(automatic, review, 4, "a")).isEqualTo(pin);
    }

    @Test
    void shouldKeepACopyThatIsLargerThanOneObjectInSeveral() {
        prepare(owner);
        var text = "0123456789abcdef".repeat(EvidenceObjects.MAX_BYTES / 16) + "the end";
        var entry = new SourceOperations.Entry(
                "s",
                "a",
                "item/a.md",
                text,
                null,
                null,
                null,
                List.of(),
                new SourceKind("scm.record"),
                null,
                List.of());
        when(sources.capture(owner.authority(), "4", "a"))
                .thenReturn(Optional.of(new SourceOperations.Snapshot(
                        "a",
                        now,
                        now.plusSeconds(60),
                        List.of("origin"),
                        List.of(3L),
                        List.of(new SourceOperations.Section("record", "complete", List.of(entry), List.of())),
                        "proof")));
        var rows = new HashMap<String, ArtifactIndex.Stored>();
        var kept = new HashMap<UUID, byte[]>();
        when(index.find(eq(7L), anyString())).thenAnswer(call -> Optional.ofNullable(rows.get(call.getArgument(1))));
        when(index.begin(eq(7L), anyString(), any(), any(), any())).thenAnswer(call -> {
            rows.put(
                    call.getArgument(1),
                    new ArtifactIndex.Stored(
                            call.getArgument(2), call.getArgument(3), "ready", "ver", call.getArgument(4), true));
            return true;
        });
        when(objects.put(eq(7L), any(), any())).thenAnswer(call -> {
            byte[] part = call.getArgument(2);
            assertThat(part.length).isLessThanOrEqualTo(EvidenceObjects.MAX_BYTES);
            kept.put(call.getArgument(1), part);
            return "ver";
        });
        when(objects.get(eq(7L), any(), eq("ver"), any(Integer.class)))
                .thenAnswer(call -> kept.get(call.<UUID>getArgument(1)));

        var pin = evidence.pin(owner, review, 4, "a");

        assertThat(kept).hasSize(2);
        assertThat(rows.values())
                .extracting(row -> Objects.requireNonNull(row.metadata()).dependencies())
                .containsOnly(List.of("origin"));
        assertThat(storedText(pin)).isEqualTo(text);
        // An erasure removed one of the objects.
        var last = rows.entrySet().stream()
                .filter(row -> Objects.requireNonNull(row.getValue().metadata()).bytes() < ObjectKey.CAPACITY)
                .findFirst()
                .orElseThrow();
        rows.remove(last.getKey());
        assertThatThrownBy(() -> storedText(pin)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldKeepAReviewByReferenceAndRecheckAccessAfterTheFirstProof() {
        prepare(owner, now.plusSeconds(60));
        var pin = evidence.pin(owner, review, 4, "a");
        verify(index)
                .retainCapture(
                        eq(7L),
                        eq(UUID.fromString(pin.at("/manifest/id").asString())),
                        eq("TRACE"),
                        eq(review),
                        anyString());
        assertThat(stored.get().orElseThrow().expiresAt()).isNull();
    }

    /** The proof of a Slack channel ends after a minute. Each later use asks for the access again. */
    @Test
    void shouldKeepASavedCaseLongerThanTheFirstProofAndRemoveItWithTheCase() {
        var admin = new PinnedSources.Access(7, 3, "case", review.toString(), 1, "OPERATIONAL");
        prepare(admin, now.plusSeconds(60));
        var pin = evidence.saveCase(admin, review, 4, "a");
        assertThat(stored.get().orElseThrow().expiresAt()).isNull();
        var later = new EvidenceService(
                sources, index, objects, fence, Clock.fixed(now.plus(Duration.ofDays(31)), ZoneOffset.UTC), tools);
        openedRecord();
        var query = PartReceipt.query("open", RECORD);
        assertThat(later.readCase(admin, review, pin, query).at("/pages/0/text").asString())
                .isEqualTo("old");
        // The work changed since. The case keeps its version while the admin can still read the work.
        when(sources.permits(any(), eq("4"), eq("a"), eq(List.of("origin")))).thenReturn(false);
        when(sources.permitsCase(admin.authority(), "4", List.of(3L), List.of("origin")))
                .thenReturn(true);
        assertThat(later.readCase(admin, review, pin, query).at("/pages/0/text").asString())
                .isEqualTo("old");
        when(sources.permitsCase(admin.authority(), "4", List.of(3L), List.of("origin")))
                .thenReturn(false);
        assertThatThrownBy(() -> later.readCase(admin, review, pin, query)).isInstanceOf(SecurityException.class);
    }

    @Test
    void removingASavedCaseRetiresItsRequestAndReleasesItsReferences() {
        var rows = mock(ArtifactRepository.class);
        var records = new ArtifactRecords(rows, mock(), JSON, mock(), mock(), mock(), List.of());
        when(rows.release(7, "SAVING", review)).thenReturn(true);
        when(rows.release(7, "CASE", review)).thenReturn(true);
        records.removeCase(7, review, 4);
        verify(rows).ofRequests(7, new String[] {EvidenceKeys.request(review, 4)});
        verify(rows).release(7, "CASE", review);
    }

    @Test
    void shouldRecheckSavedEvidenceForTheSameOwnerAndSource() {
        var admin = new PinnedSources.Access(7, 3, "case", review.toString(), 1, "OPERATIONAL");
        prepare(admin);
        var pin = evidence.saveCase(admin, review, 4, "a");
        when(index.hold(eq(7L), any())).thenReturn(true);
        var other = new PinnedSources.Access(7, 5, "case", review.toString(), 1, "OPERATIONAL");
        assertThatThrownBy(() -> evidence.readCase(other, review, pin, PartReceipt.query("open", RECORD)))
                .isInstanceOf(SecurityException.class);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThat(evidence.permitsCase(admin, review, pin)).isTrue();
            assertThat(evidence.permitsCase(other, review, pin)).isFalse();
            var trial = new PinnedSources.Access(7, 3, "run", run.toString(), 1, "OPERATIONAL").forCase(review);
            assertThat(evidence.permits(trial, UUID.randomUUID(), run, pin)).isTrue();
            when(sources.permits(admin.authority(), "4", "a", List.of("origin")))
                    .thenReturn(false);
            assertThat(evidence.permitsCase(admin, review, pin)).isFalse();
            assertThat(evidence.permits(trial, UUID.randomUUID(), run, pin)).isFalse();
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    private UUID part(List<ItemContent.Part> content) {
        var body = new ItemEvidence.Body(
                new ItemContent("4", "a", content),
                Optional.empty(),
                Optional.empty(),
                List.of(),
                List.of(),
                List.of(),
                Optional.empty());
        return new SharedParts(index, objects, Clock.fixed(now, ZoneOffset.UTC))
                .keep(
                        7,
                        UUID.randomUUID().toString(),
                        EvidenceService.JSON.writeValueAsString(body),
                        true,
                        List.of("origin"),
                        List.of(),
                        () -> true)
                .id();
    }

    private ArtifactIndex.Stored receipt() {
        return copies.values().stream()
                .filter(row ->
                        Objects.requireNonNull(row.metadata()).authority().equals("receipt"))
                .findFirst()
                .orElseThrow();
    }

    private void openedRecord() {
        var result = JSON.readTree("""
                {"state":"opened","item":"4","partType":"text","version":"a","title":"A private title",
                 "content":[{"partType":"text","partKey":"text","version":"a","format":"text","content":"old",
                             "fields":{"name":"An admitted name"}}]}
                """);
        var id = part(List.of(new ItemContent.Part(PartType.TEXT, "text", "a", ItemContent.Format.TEXT, "old")
                .fields(Map.of("name", "An admitted name"))));
        when(tools.pinned(any(), eq(review), eq(4L), eq(new ItemVersion("a", null)), eq("open"), eq(RECORD)))
                .thenReturn(new WorkTools.Answer(result, List.of(), new SourceKind("scm.record"), Optional.of(id)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"find", "open", "search", "follow"})
    void verifiesStoredReceiptsWithoutAskingTheProviderAgain(String operation) {
        var pin = capture();
        if (operation.equals("open")) openedRecord();
        else {
            var result = JSON.createObjectNode().put("state", "candidates").put("completeAt", "a");
            result.putArray("items");
            when(tools.pinned(reader, review, 4, new ItemVersion("a", null), operation, RECORD))
                    .thenReturn(new WorkTools.Answer(result, List.of()));
        }
        var response = evidence.read(reader, review, run, operation, pin, RECORD);
        assertThat(response.at("/receipt/status").asString()).isEqualTo("complete");
        if (operation.equals("open")) {
            assertThat(response.at("/result/title").asString()).isEqualTo("A private title");
            var proof = receipt();
            var identity = Objects.requireNonNull(proof.metadata())
                    .pin()
                    .required("identity")
                    .asString();
            assertThat(new SharedParts(index, objects, Clock.fixed(now, ZoneOffset.UTC), "receipt")
                            .decrypt(7, identity, proof))
                    .doesNotContain("A private title", "An admitted name", "old");
        }
        when(tools.pinned(reader, review, 4, new ItemVersion("a", null), operation, RECORD))
                .thenThrow(new AssertionError("The provider is offline"));
        var closure = JSON.createObjectNode()
                .put("review", review.toString())
                .put("run", run.toString())
                .put("kind", "unchecked");
        closure.set("pin", pin);
        var step = closure.putArray("coverage").addObject().put("step", "inspect");
        for (String section : List.of("read", "presented", "omitted")) step.putArray(section);
        step.putArray("receipts").add(response.required("receipt"));
        var verified = evidence.verified(reader, review, run, closure).orElseThrow();
        var receipt = receipt();
        assertThat(verified.reads().receipts()).containsExactly(receipt.id());
        assertThat(verified.cited()).isEmpty();
        assertThat(verified.reads().opened())
                .isEqualTo(operation.equals("open") ? Set.of(new SourceKind("scm.record")) : Set.of());
        var check = verified.reads().checkId();
        var current = ((ObjectNode) response.required("result")).deepCopy();
        var version = new ItemVersion("a", null);
        when(tools.current(eq(reader), eq(check), eq(4L), eq(version), eq(operation), eq(RECORD)))
                .thenReturn(current);
        var checks = List.of(new ReadVersions.Check(reader, check, 4, version));
        var admission =
                evidence.prepareAdmission(checks.getFirst(), verified.reads().receipts());
        verify(index, never()).receipts(7, check);
        when(index.receipts(7, check)).thenReturn(List.of(receipt.id()));
        var delivery = evidence.prepare(checks);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            admission.run(() -> {
                assertThat(evidence.compare(reader, check, 4, version)).isEqualTo(ReadVersions.State.SAME);
                when(index.receipts(7, check)).thenReturn(List.of(UUID.randomUUID()));
                assertThat(evidence.compare(reader, check, 4, version)).isEqualTo(ReadVersions.State.WITHDRAWN);
                when(index.receipts(7, check)).thenReturn(List.of(receipt.id()));
            });
            assertThatThrownBy(() -> evidence.prepareAdmission(
                            checks.getFirst(), verified.reads().receipts()))
                    .isInstanceOf(EvidenceUnavailable.class);
            delivery.run(() -> {
                assertThat(evidence.compare(reader, check, 4, version)).isEqualTo(ReadVersions.State.SAME);
                assertThatThrownBy(() -> evidence.compare(owner, check, 4, version))
                        .isInstanceOf(EvidenceUnavailable.class);
                when(index.receipts(7, check)).thenReturn(List.of());
                assertThat(evidence.compare(reader, check, 4, version)).isEqualTo(ReadVersions.State.WITHDRAWN);
                when(index.receipts(7, check)).thenReturn(List.of(receipt.id()));
            });
            assertThatThrownBy(() -> evidence.prepare(checks)).isInstanceOf(EvidenceUnavailable.class);
            assertThat(evidence.compare(reader, check, 4, version)).isEqualTo(ReadVersions.State.UNAVAILABLE);
            assertThat(evidence.evidence(checks.getFirst()).current()).isEmpty();
        } finally {
            TransactionSynchronizationManager.clear();
        }
        verify(tools, times(2)).current(reader, check, 4, version, operation, RECORD);
        var selected = evidence.evidence(checks.getFirst());
        assertThat(evidence.confirm(selected, verified.reads().opened()))
                .isEqualTo(verified.reads().opened());
        if (operation.equals("open")) current.put("version", "b");
        else
            current.withArray("items")
                    .addObject()
                    .put("item", "8")
                    .put("partType", "text")
                    .put("partKey", "text")
                    .put("version", "b");
        assertThat(evidence.compare(reader, check, 4, version)).isEqualTo(ReadVersions.State.UNAVAILABLE);
        assertThat(evidence.confirm(selected, verified.reads().opened())).isEmpty();
        var changed = evidence.prepare(checks);
        assertThat(changed.call(() -> evidence.compare(reader, check, 4, version)))
                .isEqualTo(ReadVersions.State.CHANGED);
        when(index.hold(7, receipt.id())).thenReturn(false);
        assertThat(delivery.call(() -> evidence.compare(reader, check, 4, version)))
                .isEqualTo(ReadVersions.State.WITHDRAWN);
        var query = (ObjectNode) step.at("/receipts/0/query");
        query.put("cursor", "99");
        assertThat(evidence.verified(reader, review, run, closure)).isEmpty();
        query.remove("cursor");
        copies.clear();
        assertThat(evidence.compare(reader, check, 4, version)).isEqualTo(ReadVersions.State.WITHDRAWN);
        assertThat(evidence.verified(reader, review, run, closure)).isEmpty();
    }

    @Test
    void whatHappenedNamesItsPeopleForAnErasureAndNeedsNoNewReviewWhenMoreHappens() {
        var pin = capture();
        var query = JSON.createObjectNode().put("item", "4");
        var person = new PersonIdentity(9, "ada", null);
        var result = JSON.createObjectNode()
                .put("state", "events")
                .put("item", "4")
                .put("since", "2026-01-01T00:00:00Z")
                .put("gap", "incomplete");
        result.putArray("events")
                .addObject()
                .put("event", "opened")
                .put("recorded", "2026-01-01T00:00:00Z")
                .putObject("by")
                .put("name", "Ada");
        var version = new ItemVersion("a", null);
        when(tools.pinned(reader, review, 4, version, "history", query))
                .thenReturn(new WorkTools.Answer(result, List.of(person)));

        var response = evidence.read(reader, review, run, "history", pin, query);

        assertThat(response.at("/receipt/status").asString()).isEqualTo("partial");
        assertThat(response.at("/receipt/matches").asInt()).isEqualTo(1);
        assertThat(Objects.requireNonNull(receipt().metadata()).dependencies())
                .containsExactly("origin", SourceDependencies.writer(person));
        var closure = JSON.createObjectNode()
                .put("review", review.toString())
                .put("run", run.toString())
                .put("kind", "unchecked");
        closure.set("pin", pin);
        var step = closure.putArray("coverage").addObject().put("step", "inspect");
        for (String section : List.of("read", "presented")) step.putArray(section);
        step.set("omitted", response.at("/receipt/omitted"));
        step.putArray("receipts").add(response.required("receipt"));
        var check = evidence.verified(reader, review, run, closure)
                .orElseThrow()
                .reads()
                .checkId();
        when(index.receipts(7, check)).thenReturn(List.of(receipt().id()));
        var current = result.deepCopy();
        current.withArray("events").addObject().put("event", "merged").put("recorded", "2026-01-02T00:00:00Z");
        when(tools.current(reader, check, 4, version, "history", query)).thenReturn(current);
        var checks = List.of(new ReadVersions.Check(reader, check, 4, version));
        assertThat(evidence.compare(reader, check, 4, version)).isEqualTo(ReadVersions.State.SAME);
        assertThat(evidence.prepare(checks).call(() -> evidence.compare(reader, check, 4, version)))
                .isEqualTo(ReadVersions.State.SAME);
        current.withArray("events").remove(0);
        assertThat(evidence.prepare(checks).call(() -> evidence.compare(reader, check, 4, version)))
                .isEqualTo(ReadVersions.State.UNAVAILABLE);
    }

    @Test
    void aStoredFrameIsCurrentOnlyAtItsRecordedFileRevision() {
        var pin = capture();
        var version = new ItemVersion("a", null);
        var check = UUID.randomUUID();
        var query = JSON.createObjectNode().put("item", "4").put("partType", "node");
        var result = JSON.createObjectNode()
                .put("state", "opened")
                .put("item", "4")
                .put("partType", "node")
                .put("version", "native-version");
        result.putArray("content");
        var id = part(List.of());
        var frame = new SourceKind("figma.frame");
        when(tools.pinned(reader, review, 4, version, "open", query))
                .thenReturn(new WorkTools.Answer(
                        result, List.of(), List.of(frame), Optional.of(id), Optional.of("native-version"), 9L));
        evidence.read(reader, review, run, "open", pin, query);
        var receipt = receipt();
        when(index.receipts(7, check)).thenReturn(List.of(receipt.id()));
        var key = new ReadVersions.Check(reader, check, 4, version);
        assertThat(evidence.compare(reader, check, 4, version)).isEqualTo(ReadVersions.State.SAME);
        assertThat(evidence.evidence(key).current()).containsExactly(frame);
        assertThat(evidence.compare(reader, check, 4, new ItemVersion("b", null)))
                .isEqualTo(ReadVersions.State.UNAVAILABLE);
        when(index.receipts(7, check)).thenReturn(List.of());
        assertThat(evidence.evidence(key).current()).isEmpty();
        verify(tools, never()).current(any(), any(), anyLong(), any(), any(), any());
    }

    @Test
    void listingReviewsNeverReopensFigmaCommentsWhenTheProviderIsDown() {
        var pin = capture();
        var query = JSON.createObjectNode().put("item", "4").put("partType", "comment");
        var result = JSON.createObjectNode()
                .put("state", "opened")
                .put("item", "4")
                .put("partType", "comment")
                .put("version", "thread-1");
        result.putArray("content");
        var version = new ItemVersion("a", null);
        var check = UUID.randomUUID();
        var id = part(List.of());
        when(tools.pinned(reader, review, 4, version, "open", query))
                .thenReturn(new WorkTools.Answer(result, List.of(), new SourceKind("figma.comments"), Optional.of(id)));
        evidence.read(reader, review, run, "open", pin, query);
        var receipt = receipt();
        when(index.receipts(7, check)).thenReturn(List.of(receipt.id()));
        when(tools.current(reader, check, 4, version, "open", query)).thenThrow(new EvidenceUnavailable());
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThat(evidence.compare(reader, check, 4, version)).isEqualTo(ReadVersions.State.UNAVAILABLE);
            assertThat(evidence.evidence(new ReadVersions.Check(reader, check, 4, version))
                            .current())
                    .isEmpty();
        } finally {
            TransactionSynchronizationManager.clear();
        }
        var selected = evidence.evidence(new ReadVersions.Check(reader, check, 4, version));
        assertThat(evidence.confirm(selected, Set.of(new SourceKind("figma.frame"))))
                .isEmpty();
        verify(tools, never()).current(reader, check, 4, version, "open", query);
        assertThat(evidence.confirm(selected, Set.of(new SourceKind("figma.comments"))))
                .isEmpty();
        assertThatThrownBy(() -> evidence.prepare(List.of(new ReadVersions.Check(reader, check, 4, version))))
                .isInstanceOf(EvidenceUnavailable.class);
    }

    @Test
    void retriesAReceiptReadFailureInsteadOfRefusingTheFinding() {
        var check = UUID.randomUUID();
        var input = new ReadVersions.Check(reader, check, 4, new ItemVersion("a", null));
        when(index.receipts(7, check)).thenThrow(new EvidenceUnavailable()).thenReturn(List.of());
        assertThatThrownBy(() -> evidence.prepare(List.of(input))).isInstanceOf(EvidenceUnavailable.class);
        var retry = evidence.prepare(List.of(input));
        assertThat(retry.call(() -> evidence.compare(reader, check, 4, input.revision())))
                .isEqualTo(ReadVersions.State.WITHDRAWN);
    }

    @Test
    void refusesToReturnPassagesWithoutStoredBytes() {
        var pin = capture();
        openedRecord();
        copies.clear();
        var result = evidence.read(reader, review, run, "open", pin, RECORD);
        assertThat(result.at("/result/state").asString()).isEqualTo("gap");
        assertThat(result.at("/receipt/status").asString()).isEqualTo("unavailable");
        assertThat(result.path("pages")).isEmpty();
    }

    private String storedText(JsonNode pin) {
        var closure = JSON.createObjectNode()
                .put("review", review.toString())
                .put("run", run.toString())
                .put("kind", "unchecked");
        closure.set("pin", pin);
        var step = closure.putArray("coverage").addObject().put("step", "inspect");
        for (String section : List.of("receipts", "read", "presented", "omitted")) step.putArray(section);
        return evidence.verified(reader, review, run, closure)
                .orElseThrow()
                .sections()
                .getFirst()
                .entries()
                .getFirst()
                .text();
    }

    @Test
    void recoversACompleteManifestAfterTheBucketLostItsReply() {
        var pin = capture();
        var row = stored.get().orElseThrow();
        stored.set(Optional.of(new ArtifactIndex.Stored(row.id(), null, "pending", null, row.metadata(), false)));
        when(objects.recover(7L, row.id())).thenReturn(Optional.of("ver"));

        when(sources.permits(any(), eq("4"), eq("a"), eq(List.of("origin")))).thenReturn(false);
        assertThatThrownBy(() -> evidence.pin(owner, review, 4, "a")).isInstanceOf(SecurityException.class);
        verify(objects, never()).recover(7L, row.id());

        when(sources.permits(any(), eq("4"), eq("a"), eq(List.of("origin")))).thenReturn(true);
        bytes.get()[0]++;
        assertThatThrownBy(() -> evidence.pin(owner, review, 4, "a")).isInstanceOf(IllegalStateException.class);
        verify(index).publish(7L, row.id(), "ver");
        bytes.get()[0]--;
        assertThat(evidence.pin(owner, review, 4, "a")).isEqualTo(pin);
        verify(index, times(2)).publish(7L, row.id(), "ver");
        verify(objects).put(eq(7L), eq(row.id()), any());
        verify(sources).capture(owner.authority(), "4", "a");
    }

    @Test
    void shouldReadOnlyThePinnedVersionWhenRetried() {
        var pin = capture();
        assertThat(evidence.pin(owner, review, 4, "a")).isEqualTo(pin);
        assertThat(storedText(pin)).isEqualTo("old");
        verify(sources, times(1)).capture(owner.authority(), "4", "a");
        bytes.get()[0]++;
        assertThatThrownBy(() -> storedText(pin)).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldVerifyTheSerializedResultOnlyForTheRunThatReadItsEvidence() {
        var pin = capture();
        openedRecord();
        var response = evidence.read(reader, review, run, "open", pin, RECORD);
        var source = response.at("/pages/0/source").asString();
        assertThat(response.at("/pages/0/path").asString()).isEqualTo("text");
        assertThat(response.at("/pages/0/fields/name").asString()).isEqualTo("An admitted name");
        var closure = JSON.createObjectNode()
                .put("review", review.toString())
                .put("run", run.toString())
                .put("target", "description")
                .put("kind", "check");
        closure.putObject("version").put("id", "v1").put("workflow", "describe").put("digest", "a".repeat(64));
        closure.set("pin", pin);
        var step = closure.putArray("coverage").addObject().put("step", "inspect");
        var receipts = step.putArray("receipts").add(response.path("receipt"));
        step.putArray("omitted");
        var span = JSON.createObjectNode()
                .put("source", source)
                .put("revision", "a")
                .put("from", 1)
                .put("to", 1);
        step.putArray("read").add(span.deepCopy());
        step.putArray("presented").add(span.deepCopy());
        var judgment =
                closure.putObject("judgment").put("outcome", "MET").put("summary", "The item has a description.");
        var claim = judgment.putArray("evidence")
                .addObject()
                .put("kind", "observed")
                .put("statement", "The description says old.");
        claim.putArray("quotes").add(span.put("quote", "old"));
        var result = JSON.readTree(JSON.writeValueAsBytes(closure));
        var verified = evidence.verified(reader, review, run, result).orElseThrow();
        var entries = verified.cited();
        assertThat(entries).containsOnlyKeys(source);
        assertThat(entries.values())
                .extracting(PinnedSources.Entry::kind)
                .containsExactly(new SourceKind("scm.record"));
        assertThat(entries.values()).extracting(PinnedSources.Entry::text).containsExactly("old");
        assertThat(verified.sections())
                .as("the texts of the pin")
                .extracting(SourceOperations.Section::scope)
                .contains("record");
        for (String section : List.of("receipts", "read", "presented")) {
            var forged = result.deepCopy();
            ((ObjectNode) forged.at("/coverage/0/" + section + "/0"))
                    .put(section.equals("receipts") ? "matches" : "to", 99);
            assertThat(evidence.verified(reader, review, run, forged)).isEmpty();
        }
        var search = JSON.readTree("""
                {"item":"4","partType":"changed_file","text":""}
                """);
        var member = JSON.readTree("""
                {"item":"item:4:one","partType":"changed_file","partKey":"file","version":"a"}
                """);
        var listing = JSON.createObjectNode().put("state", "candidates").put("completeAt", "a");
        listing.putArray("items").add(member);
        when(tools.pinned(reader, review, 4, new ItemVersion("a", null), "search", search))
                .thenReturn(new WorkTools.Answer(listing, List.of()));
        receipts.add(evidence.read(reader, review, run, "search", pin, search).path("receipt"));
        assertThat(evidence.verified(reader, review, run, closure)).isEmpty();
        var file = ((ObjectNode) member).deepCopy().put("state", "opened");
        file.putArray("content");
        var memberId = part(List.of());
        when(tools.pinned(reader, review, 4, new ItemVersion("a", null), "open", member))
                .thenReturn(new WorkTools.Answer(file, List.of(), new SourceKind("work.part"), Optional.of(memberId)));
        receipts.add(evidence.read(reader, review, run, "open", pin, member).path("receipt"));
        assertThat(evidence.verified(reader, review, run, closure)).isPresent();

        UUID other = UUID.randomUUID();
        var peer = new PinnedSources.Access(7, 3, "run", other.toString(), 2, "PERSONAL");
        assertThat(evidence.verified(peer, review, other, closure.put("run", other.toString())))
                .isEmpty();
        span.put("quote", "new");
        assertThat(evidence.verified(reader, review, run, closure.put("run", run.toString())))
                .isEmpty();
    }

    @Test
    void opensOnlyTheSubmittedDesignBoundToThisSenderAndManifest() {
        var sender = new PinnedSources.Access(7, 3, "review", review.toString(), 2, "BOARD");
        var runAccess = new PinnedSources.Access(7, 3, "run", run.toString(), 2, "BOARD");
        prepare(sender);
        var entries = IntStream.rangeClosed(1, 26)
                .mapToObj(i -> new SourceOperations.Entry(
                        "6:" + i,
                        "a",
                        "context/snapshot/main.txt",
                        "Note " + i,
                        null,
                        null,
                        null,
                        List.of(),
                        new SourceKind("design.work.elements"),
                        null,
                        List.of()))
                .toList();
        var snapshot = new SourceOperations.Snapshot(
                "a",
                now,
                now.plusSeconds(60),
                List.of("origin"),
                List.of(3L),
                List.of(new SourceOperations.Section("record", "complete", entries, List.of())),
                "proof");
        when(sources.capture(sender.authority(), "4", "a")).thenReturn(Optional.of(snapshot));
        var pin = evidence.pin(sender, review, 4, "a");
        var input = JSON.createObjectNode().put("item", "4").put("partType", "node");
        var opened = evidence.read(runAccess, review, run, "open", pin, input);
        assertThat(opened.at("/result/kind").asString()).isEqualTo("figma.board");
        assertThat(opened.at("/result/common").asString()).isEqualTo("design");
        assertThat(opened.at("/result/evidence")).isEqualTo(pin.at("/manifest/id"));
        assertThat(opened.at("/result/image").isMissingNode()).isTrue();
        assertThat(opened.at("/pages/0/path").asString()).isEqualTo("6:1");
        assertThat(opened.at("/receipt/cursor").asString()).isEqualTo("25");
        var last = evidence.read(
                runAccess, review, run, "open", pin, input.deepCopy().put("cursor", "25"));
        assertThat(last.at("/pages/0/text").asString()).isEqualTo("Note 26");
        assertThat(last.at("/receipt/status").asString()).isEqualTo("complete");
        var closure = JSON.createObjectNode()
                .put("review", review.toString())
                .put("run", run.toString())
                .put("kind", "checked");
        closure.set("pin", pin);
        var step = closure.putArray("coverage").addObject().put("step", "design");
        step.putArray("receipts").add(opened.path("receipt")).add(last.path("receipt"));
        step.set("omitted", opened.at("/receipt/omitted"));
        var span = JSON.createObjectNode()
                .put("source", last.at("/pages/0/source").asString())
                .put("revision", "a")
                .put("from", 1)
                .put("to", 1);
        step.putArray("read").add(span.deepCopy());
        step.putArray("presented").add(span.deepCopy());
        var quote = span.put("quote", "Note 26");
        closure.putArray("evidence")
                .addObject()
                .put("kind", "observed")
                .putArray("quotes")
                .add(quote);
        assertThat(evidence.verified(runAccess, review, run, closure)).isPresent();
        quote.put("quote", "Note 25");
        assertThat(evidence.verified(runAccess, review, run, closure)).isEmpty();
        var detail = SubmittedBoard.open(
                runAccess,
                new PinnedRead(pin, "binding", snapshot),
                "open",
                input.deepCopy().put("partType", "record"));
        assertThat(detail.source()).isEqualTo(new SourceKind("design.work.elements"));
        assertThat(detail.object())
                .contains(UUID.fromString(pin.at("/manifest/id").asString()));
        for (var invalid : List.of(
                input.deepCopy().put("version", "b"),
                input.deepCopy().put("item", "7"),
                input.deepCopy().put("partType", "attachment"),
                // A sent board has no picture: nobody can open one, also not its sender.
                input.deepCopy().put("as", "picture"),
                input.deepCopy().put("cursor", "-1"))) {
            var gap = evidence.read(runAccess, review, run, "open", pin, invalid);
            assertThat(gap.at("/result/state").asString()).isEqualTo("gap");
            assertThat(gap.path("pages").isEmpty()).isTrue();
        }
        var another = new PinnedSources.Access(7, 5, "run", run.toString(), 2, "BOARD");
        assertThatThrownBy(() -> evidence.read(another, review, run, "open", pin, input))
                .isInstanceOf(SecurityException.class);
        when(sources.permits(runAccess.authority(), "4", "a", List.of("origin")))
                .thenReturn(false);
        assertThatThrownBy(() -> evidence.read(runAccess, review, run, "open", pin, input))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void shouldDenyReadsWhenGenerationChangesOrPermissionEnds() {
        var pin = capture();
        var changed = new PinnedSources.Access(7, 3, "run", run.toString(), 3, "PERSONAL");
        assertThatThrownBy(() -> evidence.read(changed, review, run, "open", pin, RECORD))
                .isInstanceOf(SecurityException.class);
        when(sources.permits(reader.authority(), "4", "a", List.of("origin"))).thenReturn(false);
        assertThatThrownBy(() -> evidence.read(reader, review, run, "open", pin, RECORD))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void shouldRefuseAConcurrentErasureWhenTheObjectReturns() {
        var pin = capture();
        openedRecord();
        when(objects.get(eq(7L), any(), eq("ver"), any(Integer.class))).thenAnswer(_ -> {
            stored.set(Optional.empty());
            return bytes.get();
        });
        assertThatThrownBy(() -> evidence.read(reader, review, run, "open", pin, RECORD))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void shouldBindTheSealedAudienceAndOwnerBeforeAnyRead() {
        var pin = capture();
        for (var access : List.of(
                new PinnedSources.Access(7, 3, "run", run.toString(), 2, "BOARD"),
                new PinnedSources.Access(8, 3, "run", run.toString(), 2, "PERSONAL"),
                new PinnedSources.Access(7, 4, "run", run.toString(), 2, "PERSONAL"),
                new PinnedSources.Access(7, 3, "run", review.toString(), 2, "PERSONAL"))) {
            assertThatThrownBy(() -> evidence.read(access, review, run, "open", pin, RECORD))
                    .isInstanceOf(SecurityException.class);
        }
        assertThatThrownBy(() -> evidence.read(reader, UUID.randomUUID(), run, "open", pin, RECORD))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void shouldWithholdASubmittedBoardWhenThePersonIsNotTheSender() {
        var board = new PinnedSources.Access(7, 3, "review", review.toString(), 2, "BOARD");
        var entry = new SourceOperations.Entry(
                "b",
                "a",
                "item/board",
                "text",
                null,
                null,
                null,
                List.of(),
                new SourceKind("design.work.elements"),
                null,
                List.of());
        var snapshot = new SourceOperations.Snapshot(
                "a",
                now,
                now.plusSeconds(60),
                List.of("origin"),
                List.of(4L),
                List.of(new SourceOperations.Section("record", "partial", List.of(entry), List.of("selection"))),
                "proof");
        when(fence.capture()).thenReturn(mock(PersonDataCopyFence.Lease.class));
        when(sources.capture(board.authority(), "4", "a")).thenReturn(Optional.of(snapshot));
        when(sources.capture(owner.authority(), "4", "a")).thenReturn(Optional.of(snapshot));
        when(sources.permits(any(), anyString(), anyString(), any())).thenReturn(true);
        assertThatThrownBy(() -> evidence.pin(board, review, 4, "a")).isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> evidence.pin(owner, review, 4, "a")).isInstanceOf(SecurityException.class);
        verifyNoInteractions(objects);
    }

    @Test
    void shouldKeepTheReasonOfAnUnreadIssueWithTheCopyAndOutOfEachRead() {
        prepare(owner);
        var unread = new SourceOperations.Unread("acme/api#1", SourceOperations.UnreadReason.PROVIDER_ERROR);
        var issues = new SourceOperations.Section("issues", "partial", List.of(), List.of("One linked issue"));
        var section = new AtomicReference<>(issues.withUnread(List.of(unread)));
        when(sources.capture(owner.authority(), "4", "a"))
                .thenAnswer(_ -> Optional.of(new SourceOperations.Snapshot(
                        "a",
                        now,
                        now.plusSeconds(60),
                        List.of("origin"),
                        List.of(3L),
                        List.of(section.get()),
                        "proof")));
        var pin = evidence.pin(owner, review, 4, "a");
        assertThat(evidence.unread(reader, review, run, pin, "issues")).containsExactly(unread);
        assertThat(evidence.unread(reader, review, run, pin, "record")).isEmpty();
        var input = JSON.createObjectNode().put("item", "4").put("partType", "text");
        var gap = JSON.createObjectNode().put("state", "gap").put("reason", "unavailable");
        when(tools.pinned(reader, review, 4, new ItemVersion("a", null), "open", input))
                .thenReturn(new WorkTools.Answer(gap, List.of()));
        assertThat(evidence.read(reader, review, run, "open", pin, input).toString())
                .contains("unavailable")
                .doesNotContain("acme/api#1", "PROVIDER_ERROR");

        var row = stored.get().orElseThrow();
        stored.set(Optional.of(new ArtifactIndex.Stored(row.id(), now, "deleted", null, null, false)));
        assertThatThrownBy(() -> evidence.unread(reader, review, run, pin, "issues"))
                .isInstanceOf(SecurityException.class);

        // A read that says it is complete would hide the reference.
        stored.set(Optional.empty());
        section.set(
                new SourceOperations.Section("issues", "complete", List.of(), List.of()).withUnread(List.of(unread)));
        assertThatThrownBy(() -> evidence.pin(owner, review, 4, "a")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void shouldRequireTheOriginalSourceAndTheCurrentReaderAndReportLostCopies() {
        var pin = capture();
        when(index.hold(eq(7L), any())).thenReturn(true);
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThat(evidence.availability(reader, review, run, pin, 0)).isEqualTo("unavailable");
            assertThat(evidence.availability(reader, review, run, pin, 5)).isEqualTo("unavailable");
            when(sources.permitsReader(reader.authority(), 5, "4", "a", List.of("origin")))
                    .thenReturn(true);
            assertThat(evidence.availability(reader, review, run, pin, 5)).isEqualTo("available");
            when(sources.permitsReader(reader.authority(), 5, "4", "a", List.of("origin")))
                    .thenReturn(false);
            assertThat(evidence.availability(reader, review, run, pin, 5)).isEqualTo("unavailable");
            assertThat(evidence.availability(reader, review, run, pin, 3)).isEqualTo("available");
            var row = stored.get().orElseThrow();
            stored.set(Optional.of(
                    new ArtifactIndex.Stored(row.id(), null, "ready", row.version(), row.metadata(), false)));
            assertThat(evidence.availability(reader, review, run, pin, 3)).isEqualTo("expired");
            assertThat(evidence.resultAccounts(reader, review, run, pin)).isEmpty();
            stored.set(
                    Optional.of(new ArtifactIndex.Stored(row.id(), now, "ready", row.version(), row.metadata(), true)));
            assertThat(evidence.availability(reader, review, run, pin, 3)).isEqualTo("expired");
            assertThat(evidence.resultAccounts(reader, review, run, pin)).isEmpty();
            stored.set(Optional.of(new ArtifactIndex.Stored(row.id(), now, "deleted", null, null, false)));
            assertThat(evidence.availability(reader, review, run, pin, 3)).isEqualTo("deleted");
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void shouldRecheckSourceProofBeforeSavingAResult() {
        var pin = capture();
        when(index.hold(eq(7L), any())).thenReturn(true);
        assertThat(evidence.permits(reader, review, run, pin)).isFalse();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThat(evidence.permits(reader, review, run, pin)).isTrue();
            assertThat(evidence.resultAccounts(reader, review, run, pin)).contains(List.of(3L));
            assertThat(evidence.resultAccounts(reader, UUID.randomUUID(), run, pin))
                    .isEmpty();
            assertThat(evidence.resultAccounts(reader, review, UUID.randomUUID(), pin))
                    .isEmpty();
            assertThat(evidence.resultAccounts(reader.forCase(review), review, run, pin))
                    .isEmpty();
            assertThat(evidence.resultAccounts(
                            reader, review, run, JSON.createObjectNode().put("work", "4")))
                    .isEmpty();
            when(sources.permits(reader.authority(), "4", "a", List.of("origin")))
                    .thenReturn(false);
            assertThat(evidence.permits(reader, review, run, pin)).isFalse();
            assertThat(evidence.resultAccounts(reader, review, run, pin)).isEmpty();
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
        }
    }

    @Test
    void refusesTheRetiredQueryLanguageForRunsAndSavedCases() {
        var pin = capture();
        var input = JSON.createObjectNode().put("scope", "record");
        assertThatThrownBy(() -> evidence.read(reader, review, run, "source", pin, input))
                .isInstanceOf(IllegalArgumentException.class);
        stored.set(Optional.empty());
        var admin = new PinnedSources.Access(7, 3, "case", review.toString(), 1, "OPERATIONAL");
        prepare(admin);
        var saved = evidence.saveCase(admin, review, 4, "a");
        assertThatThrownBy(() -> evidence.readCase(admin, review, saved, input.put("op", "source")))
                .isInstanceOf(IllegalArgumentException.class);
        verify(tools).saveCase(admin, review, 4, new ItemVersion("a", null));
        verifyNoMoreInteractions(tools);
    }
}
