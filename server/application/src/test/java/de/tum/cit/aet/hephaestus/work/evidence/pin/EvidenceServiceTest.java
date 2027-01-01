package de.tum.cit.aet.hephaestus.work.evidence.pin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.work.evidence.Retention;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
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
    private final AtomicReference<byte[]> bytes = new AtomicReference<>(new byte[0]);
    private final Instant now = Instant.parse("2026-01-01T00:00:00Z");
    private final EvidenceService evidence = new EvidenceService(
            sources, index, objects, fence, Clock.fixed(now, ZoneOffset.UTC), new Retention(24, 90), mock());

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
        when(index.find(eq(7L), anyString())).thenAnswer(_ -> stored.get());
        when(index.begin(eq(7L), anyString(), any(), any(), any())).thenAnswer(call -> {
            stored.set(Optional.of(new ArtifactIndex.Stored(
                    call.getArgument(2), call.getArgument(3), "ready", "ver", call.getArgument(4))));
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
                            call.getArgument(2), call.getArgument(3), "ready", "ver", call.getArgument(4)));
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
        var request = (ObjectNode) body(pin);
        ((ObjectNode) request.path("query"))
                .put("op", "search")
                .put("mode", "literal")
                .put("pattern", "the end");
        var read = evidence.read(reader, review, run, request);
        assertThat(read.at("/receipt/matches").asInt()).isEqualTo(1);
        // An erasure removed one of the objects.
        var last = rows.entrySet().stream()
                .filter(row -> Objects.requireNonNull(row.getValue().metadata()).bytes() < ObjectKey.CAPACITY)
                .findFirst()
                .orElseThrow();
        rows.remove(last.getKey());
        assertThatThrownBy(() -> evidence.read(reader, review, run, request)).isInstanceOf(IllegalStateException.class);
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
                sources,
                index,
                objects,
                fence,
                Clock.fixed(now.plus(Duration.ofDays(31)), ZoneOffset.UTC),
                new Retention(24, 90),
                mock());
        var query = body(pin).required("query");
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
        var records = new ArtifactRecords(rows, mock(), JSON, mock(), mock(), mock());
        var copy = UUID.randomUUID();
        when(rows.owned(7, "CASE", review)).thenReturn(List.of(copy));
        records.removeCase(7, review, 4);
        verify(rows).ofRequests(7, new String[] {EvidenceKeys.request(review, 4)});
        verify(rows).release(7, "CASE", review, new UUID[] {copy});
    }

    @Test
    void shouldRecheckSavedEvidenceForTheSameOwnerAndSource() {
        var admin = new PinnedSources.Access(7, 3, "case", review.toString(), 1, "OPERATIONAL");
        prepare(admin);
        var pin = evidence.saveCase(admin, review, 4, "a");
        when(index.hold(eq(7L), any())).thenReturn(true);
        var other = new PinnedSources.Access(7, 5, "case", review.toString(), 1, "OPERATIONAL");
        assertThatThrownBy(() -> evidence.readCase(other, review, pin, body(pin).required("query")))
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

    private JsonNode body(JsonNode pin) {
        return JSON.valueToTree(Map.of(
                "owner",
                Map.of("kind", "run", "id", run.toString()),
                "audience",
                "PERSONAL",
                "pin",
                pin,
                "query",
                Map.of("op", "source", "scope", "record")));
    }

    @Test
    void shouldReadOnlyThePinnedVersionWhenRetried() {
        var pin = capture();
        assertThat(evidence.pin(owner, review, 4, "a")).isEqualTo(pin);
        assertThat(evidence.read(reader, review, run, body(pin))
                        .at("/pages/0/text")
                        .asString())
                .isEqualTo("old");
        verify(sources, times(1)).capture(owner.authority(), "4", "a");
        bytes.get()[0]++;
        assertThatThrownBy(() -> evidence.read(reader, review, run, body(pin)))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void shouldVerifyTheSerializedResultOnlyForTheRunThatReadItsEvidence() {
        var pin = capture();
        var response = evidence.read(reader, review, run, body(pin));
        assertThat(response.at("/pages/0/path").asString()).isEqualTo("item/description.md");
        var closure = JSON.createObjectNode()
                .put("review", review.toString())
                .put("run", run.toString())
                .put("target", "description")
                .put("kind", "check");
        closure.putObject("version").put("id", "v1").put("workflow", "describe").put("digest", "a".repeat(64));
        closure.set("pin", pin);
        var step = closure.putArray("coverage").addObject().put("step", "inspect");
        step.putArray("receipts").add(response.path("receipt"));
        step.putArray("omitted");
        var span = JSON.createObjectNode()
                .put("source", "s")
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
        assertThat(entries).containsOnlyKeys("s");
        assertThat(entries.values()).extracting(PinnedSources.Entry::text).containsExactly("old");
        assertThat(verified.sections())
                .as("the texts of the pin")
                .extracting(SourceOperations.Section::scope)
                .contains("record");
        UUID other = UUID.randomUUID();
        var peer = new PinnedSources.Access(7, 3, "run", other.toString(), 2, "PERSONAL");
        assertThat(evidence.verified(peer, review, other, closure.put("run", other.toString())))
                .isEmpty();
        span.put("quote", "new");
        assertThat(evidence.verified(reader, review, run, closure.put("run", run.toString())))
                .isEmpty();
    }

    @Test
    void shouldDenyReadsWhenGenerationChangesOrPermissionEnds() {
        var request = body(capture());
        var changed = new PinnedSources.Access(7, 3, "run", run.toString(), 3, "PERSONAL");
        assertThatThrownBy(() -> evidence.read(changed, review, run, request)).isInstanceOf(SecurityException.class);
        when(sources.permits(reader.authority(), "4", "a", List.of("origin"))).thenReturn(false);
        assertThatThrownBy(() -> evidence.read(reader, review, run, request)).isInstanceOf(SecurityException.class);
    }

    @Test
    void shouldRefuseAConcurrentErasureWhenTheObjectReturns() {
        var request = body(capture());
        when(objects.get(eq(7L), any(), eq("ver"), any(Integer.class))).thenAnswer(_ -> {
            stored.set(Optional.empty());
            return bytes.get();
        });
        assertThatThrownBy(() -> evidence.read(reader, review, run, request)).isInstanceOf(SecurityException.class);
    }

    @Test
    void shouldBindTheSealedAudienceAndOwnerBeforeAnyRead() {
        var pin = capture();
        var request = body(pin);
        for (var access : List.of(
                new PinnedSources.Access(7, 3, "run", run.toString(), 2, "BOARD"),
                new PinnedSources.Access(8, 3, "run", run.toString(), 2, "PERSONAL"),
                new PinnedSources.Access(7, 4, "run", run.toString(), 2, "PERSONAL"),
                new PinnedSources.Access(7, 3, "run", review.toString(), 2, "PERSONAL"))) {
            assertThatThrownBy(() -> evidence.read(access, review, run, request))
                    .isInstanceOf(SecurityException.class);
        }
        assertThatThrownBy(() -> evidence.read(reader, UUID.randomUUID(), run, request))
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
        var body = (ObjectNode) body(pin);
        body.set("query", JSON.valueToTree(Map.of("op", "source", "scope", "issues")));
        assertThat(evidence.read(reader, review, run, body).toString())
                .contains("One linked issue")
                .doesNotContain("acme/api#1", "PROVIDER_ERROR");

        var row = stored.get().orElseThrow();
        stored.set(Optional.of(new ArtifactIndex.Stored(row.id(), now, "deleted", null, null)));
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
            stored.set(Optional.of(new ArtifactIndex.Stored(row.id(), now, "ready", row.version(), row.metadata())));
            assertThat(evidence.availability(reader, review, run, pin, 3)).isEqualTo("expired");
            assertThat(evidence.resultAccounts(reader, review, run, pin)).isEmpty();
            stored.set(Optional.of(new ArtifactIndex.Stored(row.id(), now, "deleted", null, null)));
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
    void shouldBindResolutionToThePersonWhoAskedForTheExactRevision() {
        capture();
        stored.set(Optional.empty());
        var personal = new PinnedSources.Access(7, 3, "personal", "3", 2, "PERSONAL");
        var request = JSON.createObjectNode()
                .put("audience", "PERSONAL")
                .put("work", "4")
                .putNull("revision");
        request.putObject("owner").put("kind", "session").put("address", "personal:7/3");
        var entry = new SourceOperations.Entry(
                "page",
                "a",
                "item/document.md",
                "original",
                null,
                null,
                null,
                List.of(),
                new SourceKind("tool.document"),
                null,
                List.of());
        var snapshot = new SourceOperations.Snapshot(
                "a",
                now,
                now.plusSeconds(60),
                List.of("origin"),
                List.of(3L),
                List.of(new SourceOperations.Section("document", "complete", List.of(entry), List.of())),
                "proof");
        when(sources.capture(personal.authority(), "4", null)).thenReturn(Optional.of(snapshot));
        when(index.requestFor(eq(7L), any())).thenReturn(Optional.of("request"));
        var detail = evidence.resolve(personal, "one", request);
        var read = JSON.createObjectNode().put("audience", "PERSONAL");
        read.set("pin", detail.path("value"));
        read.set("owner", request.path("owner"));
        read.putObject("query").put("op", "source").put("scope", "document");
        assertThat(evidence.read(personal, read).at("/pages/0/text").asString()).isEqualTo("original");
        assertThatThrownBy(() -> evidence.resolve(personal, "one", request.put("revision", "other")))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> evidence.read(new PinnedSources.Access(7, 5, "personal", "5", 2, "PERSONAL"), read))
                .isInstanceOf(SecurityException.class);
    }

    @Test
    void shouldProveAnAbsentReferenceOnlyOnThePinnedTitleDescriptionAndBranch() {
        var query = JSON.readTree("""
            {"op":"search","scope":"record","mode":"issueReference","pattern":"issue reference"}
            """);
        var pin = JSON.createObjectNode().put("revision", "a");
        for (String value : List.of(
                "Fix #123", "org/repo#12", "https://example.test/issues/13", "ABC-12", "work/123-title", "plain")) {
            for (String field : List.of("title", "body", "headBranch")) {
                var record = JSON.createObjectNode()
                        .put("title", "Improve startup")
                        .put("body", "## Tests")
                        .put("headBranch", "work")
                        .put(field, value);
                var entry = new SourceOperations.Entry(
                        "s",
                        "a",
                        "item/record.json",
                        record.toString(),
                        null,
                        null,
                        null,
                        List.of(),
                        new SourceKind("scm.record"),
                        null,
                        List.of());
                var work = new PinnedRead(
                        pin,
                        "binding",
                        new SourceOperations.Snapshot(
                                "a",
                                now,
                                now.plusSeconds(60),
                                List.of("origin"),
                                List.of(3L),
                                List.of(new SourceOperations.Section("record", "complete", List.of(entry), List.of())),
                                "proof"));
                var receipt = work.read(query).path("receipt");
                var closure = JSON.createObjectNode().put("kind", "check");
                closure.set("pin", pin);
                var step = closure.putArray("coverage").addObject().put("step", "check");
                step.putArray("receipts").add(receipt);
                for (String key : List.of("omitted", "read", "presented")) step.putArray(key);
                var problem = closure.putObject("judgment")
                        .put("outcome", "NOT_MET")
                        .putArray("findings")
                        .addObject()
                        .put("kind", "missing")
                        .put("scope", "record")
                        .put("expected", "issue reference");
                problem.set("search", receipt);
                problem.putArray("quotes");
                assertThat(work.verifies(closure)).isEqualTo(value.equals("plain"));
                step.putArray("receipts");
                assertThat(work.verifies(closure)).isFalse();
            }
        }
    }
}
