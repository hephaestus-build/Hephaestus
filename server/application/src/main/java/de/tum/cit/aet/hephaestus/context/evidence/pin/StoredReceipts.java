package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.context.evidence.ReadVersions.Check;
import de.tum.cit.aet.hephaestus.context.evidence.ReadVersions.State;
import de.tum.cit.aet.hephaestus.context.evidence.WorkTools;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** A listing is evidence too. An open keeps the page boundary and the original part, never a second copy of its text. */
record StoredReceipts(
        PinnedSources.Access access, PinnedRead work, ArtifactIndex index, EvidenceObjects objects, Clock clock) {
    private static final String RECEIPT = "receipt";

    private String identity(JsonNode query, String id) {
        return PartReceipt.question(work, query).add(RECEIPT).add(id).hex();
    }

    private SharedParts receipts() {
        return new SharedParts(index, objects, clock, RECEIPT);
    }

    private record Proof(
            JsonNode query,
            ObjectNode result,
            List<SourceKind> sources,
            Optional<UUID> part,
            List<String> accounts,
            Optional<String> fixedAt,
            @Nullable Long connectionId) {}

    /** Labels help people navigate. They are neither evidence nor another stored copy of an author's title. */
    private static ObjectNode evidence(ObjectNode value) {
        var result = value.deepCopy();
        var names = List.of("title", "nativeKey", "link");
        result.remove(names);
        for (var item : result.path("items")) ((ObjectNode) item).remove(names);
        return result;
    }

    JsonNode keep(UUID review, JsonNode query, WorkTools.Answer answer) {
        var result = (ObjectNode) answer.result();
        var response = PartReceipt.answer(work, query, evidence(result));
        var key = identity(query, EvidenceQuery.text(response.path("receipt"), "id"));
        var shape = ((ObjectNode) response.required("result")).deepCopy();
        var accounts = new ArrayList<String>();
        var dependencies = work.snapshot().dependencies();
        var people = work.snapshot().accounts();
        Optional<UUID> part = Optional.empty();
        if ("opened".equals(result.path("state").asString(""))) {
            part = answer.object();
            if (part.isEmpty()) return unavailable(query);
            if (!access.audience().equals("BOARD")) {
                var original = original(part.get());
                if (original.isEmpty()) return unavailable(query);
                var metadata = original.get().metadata();
                if (metadata == null) return unavailable(query);
                dependencies = metadata.dependencies();
                people = metadata.accounts();
            }
            // The order is that of WorkTools.page, which asks for one account for each person that it names.
            for (var person : result.path("people"))
                accounts.add(person.path("accountId").asString(""));
            for (var version : result.path("versions"))
                if (version.has("author"))
                    accounts.add(version.at("/author/accountId").asString(""));
            for (var entry : result.required("content"))
                if (entry.has("writer"))
                    accounts.add(entry.at("/writer/accountId").asString(""));
            // Preserve field order for the receipt digest when replacing these fields.
            shape.putNull("content");
            if (shape.has("image")) shape.putNull("image");
        }
        // This receipt names people itself, and no stored part records them for an erasure.
        if ("events".equals(result.path("state").asString(""))) {
            var keys = new TreeSet<String>();
            answer.writers().forEach(person -> keys.add(SourceDependencies.writer(person)));
            dependencies = Stream.concat(dependencies.stream(), keys.stream())
                    .distinct()
                    .toList();
        }
        // Only the authenticated root binding can prove that a page is fixed by the reviewed revision.
        var fixedAt = answer.fixedVersion()
                .filter(version -> compare(shape, fixed(shape, version)) == State.SAME)
                .map(_ -> work.snapshot().revision());
        var proof = new Proof(query, shape, answer.sources(), part, accounts, fixedAt, answer.connectionId());
        var store = receipts();
        var text = EvidenceService.JSON.writeValueAsString(proof);
        if (part.isPresent() && !restore(query, proof).result().equals(response)) return unavailable(query);
        var row = store.keep(access.workspaceId(), key, text, true, dependencies, people, () -> true);
        if (!text.equals(store.decrypt(access.workspaceId(), key, row))) return unavailable(query);
        index.recordRead(
                access.workspaceId(),
                row.id(),
                "TRACE",
                review,
                key,
                EvidenceService.JSON.createObjectNode().put("address", key),
                null);
        return response.set("result", result);
    }

    private Optional<ArtifactIndex.Stored> original(UUID id) {
        return index.requestFor(access.workspaceId(), id)
                .flatMap(request -> index.find(access.workspaceId(), request))
                .filter(row ->
                        row.retained() && row.id().equals(id) && row.state().equals("ready"));
    }

    JsonNode unavailable(JsonNode query) {
        return PartReceipt.answer(
                work,
                query,
                EvidenceService.JSON.createObjectNode().put("state", "gap").put("reason", "unavailable"));
    }

    WorkTools.Answer get(JsonNode query, String id, Set<UUID> receipts) {
        var key = identity(query, id);
        var object = index.version(access.workspaceId(), key);
        if (object.isEmpty()) {
            // The one answer permitted without a store contains neither observations nor a completeness claim.
            var gap = unavailable(query);
            if (!id.equals(gap.at("/receipt/id").asString())) throw EvidenceQuery.invalid();
            return new WorkTools.Answer(gap, List.of());
        }
        receipts.add(object.orElseThrow());
        var text = receipts().open(access.workspaceId(), key, object.orElseThrow());
        var proof = EvidenceService.JSON.readValue(text, Proof.class);
        if (proof.part().isEmpty())
            return new WorkTools.Answer(
                    PartReceipt.answer(work, query, proof.result()),
                    List.of(),
                    proof.sources(),
                    object,
                    Optional.empty(),
                    proof.connectionId());
        return restore(query, proof);
    }

    private WorkTools.Answer restore(JsonNode query, Proof proof) {
        // A submission is the verified manifest itself. It has no separate provider part.
        if (access.audience().equals("BOARD")) {
            if (!(query instanceof ObjectNode request)) throw EvidenceQuery.invalid();
            var input = request.deepCopy();
            input.remove("op");
            var answer = SubmittedBoard.open(access, work, EvidenceQuery.text(request, "op"), input);
            if (!answer.object().equals(proof.part()) || !answer.sources().equals(proof.sources()))
                throw EvidenceQuery.invalid();
            return new WorkTools.Answer(
                    PartReceipt.answer(work, query, evidence((ObjectNode) answer.result())),
                    answer.writers(),
                    answer.sources(),
                    answer.object());
        }
        var row = original(proof.part().orElseThrow()).orElseThrow(EvidenceQuery::invalid);
        var metadata = row.metadata();
        if (metadata == null) throw EvidenceQuery.invalid();
        var bytes = new SharedParts(index, objects, clock)
                .decrypt(access.workspaceId(), EvidenceQuery.text(metadata.pin(), "identity"), row);
        var body = EvidenceService.JSON.readValue(bytes, ItemEvidence.Body.class);
        var accounts = proof.accounts().iterator();
        var page = WorkTools.page(
                proof.result().deepCopy(),
                body.content(),
                body.image(),
                body.gap(),
                body.missing(),
                Integer.parseInt(query.path("cursor").asString("0")),
                _ -> Optional.of(accounts.next()).filter(value -> !value.isEmpty()));
        return new WorkTools.Answer(
                PartReceipt.answer(work, query, evidence((ObjectNode) page)),
                body.writers(),
                proof.sources(),
                proof.part(),
                Optional.empty(),
                proof.connectionId());
    }

    private static ObjectNode fixed(ObjectNode shape, String version) {
        var state = "opened".equals(shape.path("state").asString("")) ? "opened" : "fixed";
        return EvidenceService.JSON.createObjectNode().put("state", state).put("version", version);
    }

    /**
     * What happened does not change, and a new event changes nothing that the reader saw. So each recorded event must
     * still be open to the reader. It is not after one of its people chose No AI, and after its item was closed to them.
     */
    private static State events(JsonNode then, JsonNode now) {
        if (!"events".equals(now.path("state").asString(""))) return State.UNAVAILABLE;
        var open = now.path("events").valueStream().map(StoredReceipts::event).collect(Collectors.toSet());
        return then.path("events").valueStream().map(StoredReceipts::event).allMatch(open::contains)
                ? State.SAME
                : State.UNAVAILABLE;
    }

    private static List<JsonNode> event(JsonNode event) {
        return Stream.of("event", "partType", "partKey", "version", "recorded")
                .map(event::path)
                .toList();
    }

    static State compare(JsonNode recorded, JsonNode current) {
        if ("events".equals(recorded.path("state").asString(""))) return events(recorded, current);
        if (!(current instanceof ObjectNode now)
                || !(recorded instanceof ObjectNode then)
                || (now.hasNonNull("gap") && !now.hasNonNull("cursor"))
                || (then.hasNonNull("gap") && !then.hasNonNull("cursor"))) return State.UNAVAILABLE;
        var state = then.path("state").asString("");
        if ("candidates".equals(state) && "fixed".equals(now.path("state").asString(""))) {
            var version = now.path("version");
            if (!version.isString()) return State.UNAVAILABLE;
            if (then.hasNonNull("completeAt") && !version.equals(then.path("completeAt"))) return State.CHANGED;
            return then.path("items").valueStream().allMatch(entry -> version.equals(entry.path("version")))
                    ? State.SAME
                    : State.UNAVAILABLE;
        }
        if (!state.equals(now.path("state").asString(""))) return State.UNAVAILABLE;
        if ("opened".equals(state)) {
            var version = now.path("version").asString("");
            if (version.isEmpty() || !then.hasNonNull("version")) return State.UNAVAILABLE;
            return version.equals(then.path("version").asString("")) ? State.SAME : State.CHANGED;
        }
        if (!"candidates".equals(state) || !now.path("items").isArray()) return State.UNAVAILABLE;
        return evidence(then).equals(evidence(now)) ? State.SAME : State.CHANGED;
    }

    enum Purpose {
        DISPLAY,
        OPEN,
        ADMISSION,
        DELIVERY
    }

    static State current(
            Check check,
            WorkTools tools,
            ArtifactIndex index,
            List<UUID> receipts,
            Clock clock,
            Set<SourceKind> sources,
            Purpose purpose,
            Set<SourceKind> requested) {
        boolean delivery = purpose == Purpose.DELIVERY;
        var workspace = check.access().workspaceId();
        var state = State.SAME;
        for (var id : receipts) {
            var stored = index.requestFor(workspace, id)
                    .flatMap(key -> index.find(workspace, key))
                    .filter(row -> row.retained() && row.id().equals(id) && row.metadata() != null);
            if (stored.isEmpty()) {
                if (purpose != Purpose.ADMISSION) return State.WITHDRAWN;
                state = State.UNAVAILABLE;
                continue;
            }
            var text = SharedParts.inlineReceipt(workspace, stored.orElseThrow(), clock);
            var proof = EvidenceService.JSON.readValue(text, Proof.class);
            var op = EvidenceQuery.text(proof.query(), "op");
            if (purpose == Purpose.OPEN
                    && (!op.equals("open") || proof.sources().stream().noneMatch(requested::contains))) continue;
            State result;
            if (purpose == Purpose.DISPLAY) {
                result = op.equals("history")
                                || proof.fixedAt()
                                        .filter(check.revision().value()::equals)
                                        .isPresent()
                        ? State.SAME
                        : State.UNAVAILABLE;
            } else {
                var args = (ObjectNode) proof.query().deepCopy();
                args.remove("op");
                var now = tools.current(check.access(), check.id(), check.item(), check.revision(), op, args);
                if ("unavailable".equals(now.path("reason").asString("")) && delivery) throw new EvidenceUnavailable();
                result = compare(proof.result(), now);
            }
            if (result == State.CHANGED) return result;
            if (result == State.UNAVAILABLE) state = result;
            else if (op.equals("open")) sources.addAll(proof.sources());
        }
        return state;
    }
}
