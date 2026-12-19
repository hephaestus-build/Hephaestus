package de.tum.cit.aet.hephaestus.agentruns.context;

import de.tum.cit.aet.hephaestus.agentruns.practices.spi.HistoryCustody;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyRecorder;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@NamedInterface(name = "history", propagate = false)
public class HistoryCopies {
    private final PersonDataCopyRecorder recorder;

    public HistoryCopy of(HistoryCustody custody) {
        return new HistoryCopy(
                custody.complete(), custody.copiedIdentities(), custody.repositoryIds(), custody.sourceJobIds());
    }

    public boolean record(HistoryCopy copy) {
        if (!copy.complete()) return false;
        copy.identities().forEach(recorder::recordIdentity);
        copy.repositories().forEach(recorder::recordRepository);
        copy.sourceJobs().forEach(recorder::recordCopiedJob);
        return true;
    }

    public void record(HistoryCustody custody) {
        if (!record(of(custody))) throw new IllegalArgumentException("An observation copy requires custody.");
    }
}
