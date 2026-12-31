package de.tum.cit.aet.hephaestus.work.scm.domain.stored;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

/**
 * The issues, changes and reviews that one source-control tool stores. The caller checked the workspace, the connection
 * and the reader. Every id is the id of the row, and a tool has no answer for the row of another tool. Deleted work is
 * in the answers, because only the caller knows what its absence means.
 */
public interface ToolStoredWork {
    IntegrationKind kind();

    Optional<StoredIssue> issue(long id);

    Optional<StoredChange> change(long id);

    /** The issues that the tool closes when it merges the change. */
    List<StoredIssue> closedBy(long changeId);

    /** The issues with these numbers in one repository. A number without a stored issue has no answer. */
    List<StoredIssue> issues(long repositoryId, Collection<Integer> numbers);

    List<StoredReview> reviews(Collection<Long> ids);

    List<StoredRepository> repositories(Collection<Long> ids);
}
