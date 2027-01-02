package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations;
import de.tum.cit.aet.hephaestus.context.entities.items.evidence.SourceSections;
import de.tum.cit.aet.hephaestus.context.evidence.PinnedSources;
import java.util.HashSet;

/** Refuses a capture of a source that no pin can hold. */
final class SnapshotCheck {
    private SnapshotCheck() {}

    static void require(SourceOperations.Snapshot snapshot, PinnedSources.Access access) {
        if (snapshot.receipt().isBlank()
                || snapshot.dependencies().isEmpty()
                || snapshot.dependencies().stream().anyMatch(String::isBlank)
                || snapshot.accounts().stream().anyMatch(id -> id <= 0)
                || (snapshot.sections().isEmpty() && access.audience().equals("BOARD"))
                || !snapshot.asOf().isBefore(snapshot.expiresAt())) throw EvidenceQuery.invalid();
        boolean board = access.audience().equals("BOARD");
        if (board && (access.accountId() <= 0 || !snapshot.accounts().contains(access.accountId())))
            throw new SecurityException();
        var scopes = new HashSet<String>();
        var sources = new HashSet<String>();
        for (var section : snapshot.sections()) {
            if (!scopes.add(section.scope()) || !SourceSections.validName(section.scope()))
                throw EvidenceQuery.invalid();
            switch (section.status()) {
                case "complete" -> {
                    if (!section.omissions().isEmpty() || !section.unread().isEmpty()) throw EvidenceQuery.invalid();
                }
                case "partial" -> {}
                case "unsupported", "unavailable", "withheld" -> {
                    if (!section.entries().isEmpty()) throw EvidenceQuery.invalid();
                }
                default -> throw EvidenceQuery.invalid();
            }
            for (var unread : section.unread())
                if (unread.reference().isBlank() || unread.reference().length() > 1024) throw EvidenceQuery.invalid();
            for (var entry : section.entries()) {
                if (entry.kind().equals(SourceKind.BOARD_ELEMENTS) && !board) throw new SecurityException();
                EvidenceQuery.path(entry.path());
                if (entry.source().isBlank()
                        || entry.revision().isBlank()
                        || entry.source().length() > 1024
                        || entry.revision().length() > 1024
                        || !sources.add(entry.source())
                        || sources.size() > 50000) throw EvidenceQuery.invalid();
            }
        }
    }
}
