package de.tum.cit.aet.hephaestus.learning.version;

import de.tum.cit.aet.hephaestus.learning.version.dto.PracticePackageChangesDTO;
import de.tum.cit.aet.hephaestus.learning.version.dto.PracticePackageChangesDTO.PackageRef;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

/** The packages needed for one history or list of offers. File contents stay in the database. */
public final class WorkflowComparison {
    private final Map<Long, List<WorkflowVersionRepository.FileDigest>> files;

    WorkflowComparison(List<WorkflowVersionRepository.FileDigest> rows) {
        files = rows.stream().collect(Collectors.groupingBy(WorkflowVersionRepository.FileDigest::getId));
    }

    public @Nullable PracticePackageChangesDTO between(@Nullable WorkflowPin before, @Nullable WorkflowPin after) {
        if (Objects.equals(before, after)) return null;
        return differences(reference(before), reference(after), digests(before), digests(after));
    }

    private static PracticePackageChangesDTO differences(
            @Nullable PackageRef before,
            @Nullable PackageRef after,
            Map<String, String> old,
            Map<String, String> next) {
        return new PracticePackageChangesDTO(
                before,
                after,
                next.keySet().stream()
                        .filter(path -> !old.containsKey(path))
                        .sorted()
                        .toList(),
                next.keySet().stream()
                        .filter(path -> old.containsKey(path) && !Objects.equals(old.get(path), next.get(path)))
                        .sorted()
                        .toList(),
                old.keySet().stream()
                        .filter(path -> !next.containsKey(path))
                        .sorted()
                        .toList());
    }

    public @Nullable PackageRef reference(@Nullable WorkflowPin pin) {
        if (pin == null) return null;
        var row = Objects.requireNonNull(files.get(pin.workflowVersionId())).getFirst();
        return new PackageRef(row.getWorkflowKey(), row.getVersion(), pin.practiceKey());
    }

    private Map<String, String> digests(@Nullable WorkflowPin pin) {
        if (pin == null) return Map.of();
        return Objects.requireNonNull(files.get(pin.workflowVersionId())).stream()
                .collect(Collectors.toMap(
                        WorkflowVersionRepository.FileDigest::getPath,
                        WorkflowVersionRepository.FileDigest::getDigest));
    }
}
