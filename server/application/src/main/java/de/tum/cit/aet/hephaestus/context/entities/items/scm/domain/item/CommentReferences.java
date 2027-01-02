package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DeliveredIssueCommentLookup.DeliveredComment;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DeliveredPullRequestCommentLookup.CommentIds;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Native ids that the tool's receipts name. The mirror must still confirm the provider and pull request. */
public interface CommentReferences {
    IntegrationKind kind();

    CommentIds ids(List<DeliveredComment> receipts);

    Set<Long> issueIds(List<DeliveredComment> receipts);

    /** The part after {@code #} that opens this comment on the page of its work. */
    Optional<String> fragment(String receipt);

    static Optional<String> fragment(String receipt, String prefix, String anchor) {
        var ids = new HashSet<Long>();
        if (receipt.startsWith(prefix)) add(ids, receipt.substring(prefix.length()));
        return ids.stream().findFirst().map(id -> anchor + id);
    }

    static void add(Set<Long> ids, String text) {
        try {
            long id = Long.parseLong(text);
            if (id > 0 && Long.toString(id).equals(text)) ids.add(id);
        } catch (NumberFormatException ignored) {
            // Opaque ids and numbers outside the mirror's bigint range cannot match a native id.
        }
    }
}
