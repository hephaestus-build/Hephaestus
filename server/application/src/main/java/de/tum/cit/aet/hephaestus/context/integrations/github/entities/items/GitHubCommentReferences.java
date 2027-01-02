package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.CommentReferences;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DeliveredIssueCommentLookup.DeliveredComment;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DeliveredPullRequestCommentLookup.CommentIds;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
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
        return ids(receipts).general();
    }

    @Override
    public CommentIds ids(List<DeliveredComment> receipts) {
        var general = new HashSet<Long>();
        var inline = new HashSet<Long>();
        for (var receipt : receipts) {
            var id = receipt.externalRef();
            if (id.startsWith("issue:")) CommentReferences.add(general, id.substring("issue:".length()));
            else if (id.startsWith("review:")) CommentReferences.add(inline, id.substring("review:".length()));
        }
        return new CommentIds(Set.copyOf(general), Set.copyOf(inline), Set.of());
    }

    @Override
    public Optional<String> fragment(String receipt) {
        return CommentReferences.fragment(receipt, "issue:", "issuecomment-")
                .or(() -> CommentReferences.fragment(receipt, "review:", "discussion_r"));
    }
}
