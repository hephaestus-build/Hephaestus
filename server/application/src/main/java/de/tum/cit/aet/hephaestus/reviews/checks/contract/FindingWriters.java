package de.tum.cit.aet.hephaestus.reviews.checks.contract;

import de.tum.cit.aet.hephaestus.context.evidence.EvidenceWriters.Writers;
import java.util.Collection;
import java.util.UUID;

/**
 * Whose words a text about a Finding can show. Nobody knows which of them the text repeats, so this names everybody whose
 * words are evidence for the Finding or for an answer that it explains.
 */
public interface FindingWriters {
    Writers of(long workspaceId, Collection<UUID> versionIds);
}
