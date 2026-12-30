package de.tum.cit.aet.hephaestus.work.integrations.github;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.CommentReferences;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredIssueCommentLookup.DeliveredComment;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredPullRequestCommentLookup.CommentIds;
import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.springframework.stereotype.Component;

@Component
public class GitHubCommentReferences implements CommentReferences {
    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITHUB;
    }

    @Override
    public Set<Long> issueIds(List<DeliveredComment> receipts) {
        var ids = new HashSet<>(ids(receipts).general());
        for (var receipt : receipts) CommentReferences.add(ids, receipt.externalRef());
        return Set.copyOf(ids);
    }

    @Override
    public CommentIds ids(List<DeliveredComment> receipts) {
        var general = new HashSet<Long>();
        var inline = new HashSet<Long>();
        var reviews = new HashSet<Long>();
        for (var receipt : receipts) {
            var url = receipt.url();
            if (url == null) continue;
            String fragment;
            try {
                fragment = URI.create(url).getFragment();
            } catch (IllegalArgumentException malformed) {
                continue;
            }
            if (fragment == null) continue;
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
