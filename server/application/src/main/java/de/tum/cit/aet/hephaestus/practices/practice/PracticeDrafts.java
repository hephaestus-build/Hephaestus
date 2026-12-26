package de.tum.cit.aet.hephaestus.practices.practice;

import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Reads of practices that include drafts, for the admin paths and the trials of a draft (ADR 0118 decision 7). */
@Component
@RequiredArgsConstructor
public class PracticeDrafts {
    private final PracticeRepository practices;

    /** The practice with this slug, in use or draft. */
    @Transactional(readOnly = true)
    public Optional<Practice> find(long workspaceId, String slug) {
        return practices.findWithDraftsByWorkspaceIdAndSlug(workspaceId, slug);
    }
}
