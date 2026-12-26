package de.tum.cit.aet.hephaestus.work.scm.gitlab.issuecomment;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.CommentReferences;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredIssueCommentLookup.DeliveredComment;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup.CommentIds;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
class GitLabCommentReferences implements CommentReferences {
    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public CommentIds ids(List<DeliveredComment> receipts) {
        var notes = new HashSet<Long>();
        for (var receipt : receipts) {
            var ref = receipt.externalRef();
            if (ref.startsWith("gid://gitlab/Note/"))
                CommentReferences.add(notes, ref.substring("gid://gitlab/Note/".length()));
            else if (ref.startsWith("gid://gitlab/DiffNote/"))
                CommentReferences.add(notes, ref.substring("gid://gitlab/DiffNote/".length()));
            else CommentReferences.add(notes, ref);
        }
        var ids = Set.copyOf(notes);
        return new CommentIds(ids, ids, Set.of());
    }
}
