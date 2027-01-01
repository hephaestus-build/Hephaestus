package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import tools.jackson.databind.JsonNode;

/** A read and its replay use only this version. The binding includes a nonce kept inside the object. */
record PinnedRead(JsonNode pin, String binding, SourceOperations.Snapshot snapshot) {
    /** A related item or an ambiguous section cannot inherit the original record's delivery permissions. */
    SourceKind source(JsonNode query, String revision) {
        if (pin.path("work").equals(query.path("item")) && snapshot.revision().equals(revision)) {
            var kinds = snapshot.sections().stream()
                    .filter(section -> section.scope().equals(query.path("part").asString("")))
                    .flatMap(section -> section.entries().stream())
                    .map(SourceOperations.Entry::kind)
                    .distinct()
                    .limit(2)
                    .toList();
            if (kinds.size() == 1) return kinds.getFirst();
        }
        return new SourceKind("work.part");
    }
}
