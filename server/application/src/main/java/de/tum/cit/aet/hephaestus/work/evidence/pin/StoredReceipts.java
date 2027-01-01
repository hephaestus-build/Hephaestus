package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.work.evidence.PinnedSources;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.WorkTools;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** A listing is evidence too. An open keeps the page boundary and the original part, never a second copy of its text. */
record StoredReceipts(
        PinnedSources.Access access, PinnedRead work, ArtifactIndex index, EvidenceObjects objects, Clock clock)
        implements EvidenceCoverage.StoredAnswers {
    private static final String RECEIPT = "receipt";

    private String identity(JsonNode query, String id) {
        return PartReceipt.question(work, query).add(RECEIPT).add(id).hex();
    }

    private SharedParts receipts() {
        return new SharedParts(index, objects, clock, RECEIPT);
    }

    private record Proof(ObjectNode result, String source, Optional<UUID> part, List<String> accounts) {}

    /** Labels help people navigate. They are neither evidence nor another stored copy of an author's title. */
    private static ObjectNode evidence(ObjectNode value) {
        var result = value.deepCopy();
        var names = List.of("title", "nativeKey", "link", "placeName");
        result.remove(names);
        for (var item : result.path("items")) ((ObjectNode) item).remove(names);
        for (var section : result.path("content")) ((ObjectNode) section).remove("placeName");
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
            for (var entry : result.required("content"))
                if (entry.has("byline"))
                    accounts.add(entry.at("/byline/accountId").asString(""));
            // Preserve field order for the receipt digest when replacing these fields.
            shape.putNull("content");
            if (shape.has("image")) shape.putNull("image");
        }
        var proof = new Proof(shape, answer.source().value(), part, accounts);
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

    @Override
    public WorkTools.Answer get(JsonNode query, String id) {
        var key = identity(query, id);
        var object = index.version(access.workspaceId(), key);
        if (object.isEmpty()) {
            // The one answer permitted without a store contains neither observations nor a completeness claim.
            var gap = unavailable(query);
            if (!id.equals(gap.at("/receipt/id").asString())) throw EvidenceQuery.invalid();
            return new WorkTools.Answer(gap, List.of());
        }
        var text = receipts().open(access.workspaceId(), key, object.orElseThrow());
        var proof = EvidenceService.JSON.readValue(text, Proof.class);
        if (proof.part().isEmpty())
            return new WorkTools.Answer(
                    PartReceipt.answer(work, query, proof.result()), List.of(), new SourceKind(proof.source()), object);
        return restore(query, proof);
    }

    private WorkTools.Answer restore(JsonNode query, Proof proof) {
        // A submission is the verified manifest itself. It has no separate provider part.
        if (access.audience().equals("BOARD")) {
            if (!(query instanceof ObjectNode request)) throw EvidenceQuery.invalid();
            var input = request.deepCopy();
            input.remove("op");
            var answer = SubmittedBoard.open(access, work, EvidenceQuery.text(request, "op"), input);
            if (!answer.object().equals(proof.part())
                    || !answer.source().value().equals(proof.source())) throw EvidenceQuery.invalid();
            return new WorkTools.Answer(
                    PartReceipt.answer(work, query, evidence((ObjectNode) answer.result())),
                    answer.writers(),
                    answer.source(),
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
                Integer.parseInt(query.path("cursor").asString("0")),
                _ -> Optional.of(accounts.next()).filter(value -> !value.isEmpty()));
        return new WorkTools.Answer(
                PartReceipt.answer(work, query, evidence((ObjectNode) page)),
                body.writers(),
                new SourceKind(proof.source()),
                proof.part());
    }
}
