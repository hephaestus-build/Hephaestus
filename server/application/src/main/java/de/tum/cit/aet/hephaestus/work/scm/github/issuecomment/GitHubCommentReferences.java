package de.tum.cit.aet.hephaestus.work.scm.github.issuecomment;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.CommentReferences;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredIssueCommentLookup.DeliveredComment;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup.CommentIds;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
class GitHubCommentReferences implements CommentReferences {
    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public CommentIds ids(List<DeliveredComment> receipts) {
        var general = new HashSet<Long>();
        var inline = new HashSet<Long>();
        var reviews = new HashSet<Long>();
        for (var receipt : receipts) {
            var url = receipt.url();
            if (url == null) continue;
            var parts = url.split("#", 3);
            if (parts.length < 2) continue;
            var fragment = parts[1];
            if (fragment.startsWith("issuecomment-"))
                CommentReferences.add(general, fragment.substring("issuecomment-".length()));
            else if (fragment.startsWith("discussion_r"))
                CommentReferences.add(inline, fragment.substring("discussion_r".length()));
            else if (fragment.startsWith("pullrequestreview-"))
                CommentReferences.add(reviews, fragment.substring("pullrequestreview-".length()));
        }
        return new CommentIds(Set.copyOf(general), Set.copyOf(inline), Set.copyOf(reviews));
    }
}
