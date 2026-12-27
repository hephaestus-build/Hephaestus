package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues;
import java.time.Instant;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * Where one GitHub issue of a report is, or can be after a create with an unclear result. The issue's action keeps it
 * as JSON in {@code readback_ref} until the issue needs nothing more. It holds no person data.
 *
 * @param repositoryId null while only the repository's name is known. A removal then resolves the ids
 * @param number null while no answer of GitHub showed the issue
 * @param publicIssue true when the issue is in a public repository, so its removal moves it to the private one first
 * @param confirmed GitHub showed the issue here and no move has started since. An unclear move leaves no mark.
 * @param since the earliest time the issue can have been created. A read by the marker starts there
 */
record IssuePlace(
        String repository,
        @Nullable Long repositoryId,
        @Nullable String repositoryNodeId,
        @Nullable Long installationId,
        @Nullable Long number,
        @Nullable String node,
        boolean publicIssue,
        Instant since,
        @Nullable Boolean confirmed) {

    /** The repository that a create goes to, before the create. */
    static IssuePlace in(ProductFeedbackIssues.Repository repository, Instant since) {
        return new IssuePlace(
                repository.fullName(),
                repository.id(),
                repository.nodeId(),
                repository.installationId(),
                null,
                null,
                !repository.isPrivate(),
                since,
                null);
    }

    /** A repository of which only the name is known. */
    static IssuePlace named(String repository, boolean publicIssue, Instant since) {
        return new IssuePlace(repository, null, null, null, null, null, publicIssue, since, null);
    }

    /** The same place with the ids that GitHub gave for the repository's name. */
    IssuePlace resolved(ProductFeedbackIssues.Repository repository) {
        return new IssuePlace(
                repository.fullName(),
                repository.id(),
                repository.nodeId(),
                repository.installationId(),
                number,
                node,
                publicIssue,
                since,
                confirmed);
    }

    /** The issue that GitHub showed in this repository. */
    IssuePlace at(ProductFeedbackIssues.Issue issue) {
        return new IssuePlace(
                repository,
                repositoryId,
                repositoryNodeId,
                installationId,
                issue.number(),
                issue.nodeId(),
                publicIssue,
                since,
                true);
    }

    /** The public number stays available for a check, but no longer proves where the issue is. */
    IssuePlace moving() {
        return new IssuePlace(
                repository, repositoryId, repositoryNodeId, installationId, number, node, publicIssue, since, null);
    }

    /** The repository with its ids, which a place without ids does not have. */
    ProductFeedbackIssues.Repository home() {
        return new ProductFeedbackIssues.Repository(
                Objects.requireNonNull(repositoryId),
                repositoryNodeId == null ? "" : repositoryNodeId,
                repository,
                Objects.requireNonNull(installationId),
                !publicIssue);
    }

    /** The issue; a place without a number has none. */
    ProductFeedbackIssues.Issue issue() {
        return new ProductFeedbackIssues.Issue(
                Objects.requireNonNull(number), node == null ? "" : node, Objects.requireNonNull(url()));
    }

    @Nullable
    String url() {
        return number == null ? null : "https://github.com/" + repository + "/issues/" + number;
    }

    /** Whether both places show the same issue. */
    boolean sameIssue(IssuePlace other) {
        return number != null
                && repositoryId != null
                && number.equals(other.number)
                && repositoryId.equals(other.repositoryId);
    }
}
