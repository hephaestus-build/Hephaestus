package de.tum.cit.aet.hephaestus.practices.practice;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Reads of practices that include drafts, for the admin paths and the trials of a draft (ADR 0118 decision 7). */
@NamedInterface(name = "practice", propagate = false)
@Component
@RequiredArgsConstructor
public class PracticeDrafts {
    private final PracticeRepository practices;

    /** The practice with this slug, in use or draft. */
    @Transactional(readOnly = true)
    public Optional<Practice> find(long workspaceId, String slug) {
        return practices.findWithDraftsByWorkspaceIdAndSlug(workspaceId, slug);
    }

    /** The slug of each practice, in use or draft, by practice ID. */
    @Transactional(readOnly = true)
    public Map<Long, String> slugs(long workspaceId, Collection<Long> ids) {
        return practices.findWithDraftsByWorkspaceIdAndIdInOrderBySlugAsc(workspaceId, ids).stream()
                .collect(Collectors.toMap(Practice::getId, Practice::getSlug));
    }
}
