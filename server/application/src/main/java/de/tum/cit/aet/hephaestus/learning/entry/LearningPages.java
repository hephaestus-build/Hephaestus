package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.learning.entry.dto.LearningEntryDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** The page of one entry for the signed-in reader. It can ask a tool, so it runs outside a transaction. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class LearningPages {
    private final LearningReads reads;
    private final LearningPlaces places;

    /** An entry in its published words. It opens also when it is archived, because older Checks and Findings name it. */
    public LearningEntryDTO entry(WorkspaceContext ctx, String key) {
        var entry = reads.stored(ctx, key);
        var place = entry.place();
        return place == null || places.canOpen(ctx, place) ? entry : entry.withoutPlace();
    }
}
