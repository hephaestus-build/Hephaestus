package de.tum.cit.aet.hephaestus.mentoring.memory;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PersonalGoalExportAdapter {
    private final PersonalGoals goals;

    // ExportGenerationWorker binds the owner and holds the source fence before this read.
    public @Nullable Goal goal(long accountId) {
        return goals.goalForExport(accountId);
    }

    /** The goal's words, and the address of the workspace whose private answers may use it, unless it has none. */
    public record Goal(String words, @Nullable String workspaceSlug) {}
}
