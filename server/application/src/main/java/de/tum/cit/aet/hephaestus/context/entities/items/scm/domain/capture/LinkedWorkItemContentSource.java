package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture;

import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.git.CommitMessages;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredChange;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.integrations.git.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

// Textual issue references are candidates for the review to interpret.
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class LinkedWorkItemContentSource {

    /** Number references cannot prove that all linked work was found, so this source always states it. */
    public static final String NOT_PROVEN_COMPLETE = "LINKED_WORK_NOT_PROVEN_COMPLETE";

    public static final SourceKind KIND = new SourceKind("scm.linked-work-items");

    private static final String BODY_PROVENANCE =
            "The body below is the issue's text as mirrored when this was captured; these dates are the issue's, not"
                    + " when any line of it was written.";
    private final GitRepositoryManager gitRepositoryManager;

    public IssueMentions mentions(ScmCapturedWork work, ReviewRepositoryPreparer.@Nullable PreparedReview range) {
        var references = new IssueReferences(work);
        references.collect("title", work.title());
        references.collect("body", work.body());
        references.branch(work.sourceBranch());
        if (range != null) collectMessages(references, range);
        return references.mentions(range != null);
    }

    private void collectMessages(IssueReferences references, ReviewRepositoryPreparer.PreparedReview range) {
        gitRepositoryManager.forEachCommitSignature(
                range.key(),
                range.base(),
                range.head(),
                commit -> references.collect(null, CommitMessages.withoutTrailerAddresses(commit.message())));
    }

    /** The same context from a change and the issues that it closes, as stored now. */
    public static Optional<ItemVersion> currentClosingMaterialVersion(
            StoredChange change, List<StoredIssue> closingIssues) {
        return currentClosingMaterialVersion(
                change.work().repository().id(),
                change.head(),
                change.work().title(),
                change.work().body(),
                closingIssues);
    }

    /** The same context from a pull request's stored head, title and description, without its entity. */
    public static Optional<ItemVersion> currentClosingMaterialVersion(
            long repositoryId,
            @Nullable String head,
            @Nullable String title,
            @Nullable String body,
            List<StoredIssue> closingIssues) {
        if (closingIssues.isEmpty()
                || closingIssues.stream().anyMatch(issue -> issue.work().deletedAt() != null)) {
            return Optional.empty();
        }
        List<@Nullable String> parts = new ArrayList<>();
        parts.add(head);
        parts.add(title);
        parts.add(body);
        closingIssues.stream()
                .sorted(Comparator.comparingLong(
                                (StoredIssue issue) -> key(issue).repositoryId())
                        .thenComparingInt(issue -> key(issue).number()))
                .forEach(issue -> {
                    var linked = key(issue);
                    parts.add(
                            linked.repositoryId() == repositoryId
                                    ? Integer.toString(linked.number())
                                    : linked.repositoryId() + "#" + linked.number());
                    parts.add(text(issue));
                });
        return Optional.of(ScmVersion.ofContentDigest(parts.toArray(String[]::new)));
    }

    private record IssueKey(long repositoryId, int number) {}

    private static IssueKey key(StoredIssue issue) {
        return new IssueKey(issue.work().repository().id(), issue.work().number());
    }

    private static String text(StoredIssue issue) {
        var work = issue.work();
        // Dates need quotable text so the review can cite when the issue opened or closed.
        String dates = "Opened "
                + (work.createdAt() == null ? "at an unknown time" : work.createdAt())
                + (work.closedAt() == null ? "" : ", closed " + work.closedAt())
                + (work.state() == null ? "" : ", state " + work.state().name())
                + ".";
        return "# " + work.title() + "\n\n" + dates + "\n" + BODY_PROVENANCE + "\n\n"
                + (work.body() == null ? "" : work.body());
    }
}
