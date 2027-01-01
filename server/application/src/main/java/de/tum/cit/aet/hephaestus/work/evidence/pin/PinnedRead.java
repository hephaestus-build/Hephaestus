package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import tools.jackson.databind.JsonNode;

/** A read and its replay use only this version. The binding includes a nonce kept inside the object. */
record PinnedRead(JsonNode pin, String binding, SourceOperations.Snapshot snapshot) {}
