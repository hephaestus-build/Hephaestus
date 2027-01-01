package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.learning.version.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.learning.version.PracticeFiles;
import de.tum.cit.aet.hephaestus.learning.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.learning.version.StoredWorkflows;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Finds the practices that are larger than a save permits. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PracticeSizes {
    private final PracticeRepository rows;
    private final PracticeVersionService versions;
    private final StoredWorkflows workflows;
    private final PracticeFiles files;

    public record TooLarge(String practiceSlug, long sizeBytes) {}

    /**
     * The practices in use, and the drafts, whose current version is larger than a save permits. They stay in use. An edit
     * must first make them smaller.
     */
    @Transactional(readOnly = true)
    public List<TooLarge> tooLarge(WorkspaceContext ctx) {
        var packaged = new HashMap<Long, Map<String, String>>();
        return rows.findWithDraftsByWorkspaceIdOrderBySlugAsc(ctx.id()).stream()
                .flatMap(practice -> {
                    var version = practice.getCurrentVersion();
                    var pin = version.getWorkflow();
                    var excess = files.excess(
                            new CatalogPracticeDocument(practice.getKind(), null, versions.definitionOf(version)),
                            pin == null
                                    ? Map.of()
                                    : packaged.computeIfAbsent(
                                            pin.workflowVersionId(), id -> workflows.files(ctx.id(), id)));
                    return excess.stream().mapToObj(size -> new TooLarge(practice.getSlug(), size));
                })
                .toList();
    }
}
