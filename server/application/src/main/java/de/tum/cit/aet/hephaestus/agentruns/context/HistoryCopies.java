package de.tum.cit.aet.hephaestus.agentruns.context;

import de.tum.cit.aet.hephaestus.agentruns.practices.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyRecorder;
import de.tum.cit.aet.hephaestus.mentor.practices.spi.FeedbackHistoryEntry;
import java.util.Collection;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NamedInterface(name = "history", propagate = false)
public class HistoryCopies {
    private final PersonDataCopyRecorder recorder;

    public HistoryCopy of(FeedbackHistoryEntry entry) {
        return new HistoryCopy(
                entry.copyAuthorityComplete(), entry.copiedIdentities(), entry.repositoryIds(), entry.sourceJobIds());
    }

    /**
     * Everyone whose words these pieces can hold. Null when that is not known: a piece without its own copy record can
     * hold words of people whom its results do not name, and a piece whose results may not be read names nobody.
     */
    public static @Nullable List<PersonCopyIdentity> people(Collection<FeedbackHistoryEntry> entries) {
        if (!entries.stream().allMatch(entry -> entry.copiesRecorded() && entry.copyAuthorityComplete())) return null;
        return entries.stream()
                .flatMap(entry -> entry.copiedIdentities().stream())
                .distinct()
                .toList();
    }

    public boolean record(HistoryCopy copy) {
        if (!copy.complete()) return false;
        copy.identities().forEach(recorder::recordIdentity);
        copy.repositories().forEach(recorder::recordRepository);
        copy.sourceJobs().forEach(recorder::recordCopiedJob);
        return true;
    }

    public void record(HistoryCustody custody) {
        if (!record(new HistoryCopy(
                custody.complete(), custody.copiedIdentities(), custody.repositoryIds(), custody.sourceJobIds())))
            throw new IllegalArgumentException("An observation copy requires custody.");
    }
}
