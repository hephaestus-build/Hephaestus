package de.tum.cit.aet.hephaestus.ai.contract;

import java.util.Set;
import java.util.UUID;

/** The account's report drafts, even before their first call. */
public interface ReportDrafts {
    Set<UUID> draftIds(long accountId);
}
