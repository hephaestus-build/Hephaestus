package de.tum.cit.aet.hephaestus.ai.usage.contract;

import java.util.Collection;
import java.util.UUID;

/** The caller holds the filings and reports until it deletes the reports in this transaction. */
public interface ReportDraftCleanup {
    /** Retains the charges without a report identifier and removes all generations of the drafts. */
    void forgetDrafts(Collection<UUID> reportIds);
}
