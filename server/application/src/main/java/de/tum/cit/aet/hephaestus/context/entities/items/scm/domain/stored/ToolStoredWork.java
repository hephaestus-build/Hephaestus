package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The issues, changes and reviews that one source-control tool stores. The caller checks the workspace, the connection
 * and the reader. Every id is the id of a row, and a tool has no answer for the row of another tool. Deleted work is in
 * the answers, because only the caller knows what its absence means.
 */
public interface ToolStoredWork {
    /** The version fields of an issue or a change. */
    Optional<StoredRevision> revision(long id);

    Optional<StoredIssue> issue(long id);

    Optional<StoredChange> change(long id);

    /** The single checks of the head of a change. Empty for a tool that names no single checks. */
    Optional<HeadCheckRuns> checks(long changeId);

    /** The issues that the tool closes when it merges the change, by repository and number. */
    List<StoredIssue> closedBy(ItemRef change);

    /** The issues with these numbers in one repository. A number without a stored issue has no answer. */
    List<StoredIssue> issues(long repositoryId, Collection<Integer> numbers);

    /**
     * The ids of the changes with these numbers in one repository. Empty for a tool that numbers issues and changes
     * apart: a number that names an issue there never names a change.
     */
    Map<Integer, Long> changesNumbered(long repositoryId, Collection<Integer> numbers);

    /** The reviews with these ids, in any state. */
    List<StoredReview> reviews(Collection<Long> ids);
}
