package de.tum.cit.aet.hephaestus.work.evidence.capture;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/**
 * What any server needs to build a captured checkout again: the repository, the commit and the tree it checked out.
 * The checkout digest verifies the rebuilt worktree. The Git objects include the histories of the commit and, if
 * recorded, the review base. The other recorded files come from the capture.
 *
 * @param review the review whose provider ref reaches a commit that no branch holds, such as a fork's head
 * @param base the review base captured with the checkout, or null for a scan or an older capture
 * @param paths the files of a scan's partial checkout, which has no {@code .git}; null for the whole tree
 */
public record CheckoutKey(
        long repositoryId,
        String commit,
        String tree,
        @Nullable Integer review,
        @Nullable List<String> paths,
        @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String base) {
    private static final Pattern OBJECT_ID = Pattern.compile("[0-9a-f]{40}|[0-9a-f]{64}");

    public CheckoutKey(
            long repositoryId, String commit, String tree, @Nullable Integer review, @Nullable List<String> paths) {
        this(repositoryId, commit, tree, review, paths, null);
    }

    public CheckoutKey {
        if (repositoryId <= 0
                || !OBJECT_ID.matcher(commit).matches()
                || !OBJECT_ID.matcher(tree).matches()
                || (base != null && (paths != null || !OBJECT_ID.matcher(base).matches())))
            throw new IllegalArgumentException("Invalid checkout key");
        paths = paths == null ? null : paths.stream().sorted().distinct().toList();
    }
}
