package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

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
public class GitLabCommentReferences implements CommentReferences {
    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public CommentIds ids(List<DeliveredComment> receipts) {
        var ids = issueIds(receipts);
        return new CommentIds(ids, ids, Set.of());
    }

    @Override
    public Set<Long> issueIds(List<DeliveredComment> receipts) {
        return noteIds(receipts.stream().map(DeliveredComment::externalRef).toList());
    }

    @Override
    public Optional<String> fragment(String receipt) {
        return CommentReferences.fragment(receipt, "note:", "note_");
    }

    public static Set<Long> noteIds(List<String> references) {
        var notes = new HashSet<Long>();
        for (var id : references) {
            if (id.startsWith("note:")) CommentReferences.add(notes, id.substring("note:".length()));
        }
        return Set.copyOf(notes);
    }
}
