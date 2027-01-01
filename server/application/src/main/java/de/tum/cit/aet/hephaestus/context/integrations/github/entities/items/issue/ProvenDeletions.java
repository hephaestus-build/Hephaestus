package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * The issues, or the pull requests, of one repository that no longer exist in their tool.
 *
 * @param complete whether the tool gave each answer that was asked for
 */
public record ProvenDeletions(List<StoredIssue> issues, boolean complete) {
    static final ProvenDeletions NONE = new ProvenDeletions(List.of(), true);

    public Set<Integer> numbers() {
        return issues.stream().map(StoredIssue::number).collect(Collectors.toSet());
    }
}
