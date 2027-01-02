package de.tum.cit.aet.hephaestus.context.queries.activity.overview;

import static de.tum.cit.aet.hephaestus.context.entities.items.spi.EvidenceReader.plain;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmLinks;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkHistory.Reply;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkDiscussionsDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkDiscussionsDTO.WorkAnchorDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkDiscussionsDTO.WorkReplyDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkDiscussionsDTO.WorkReviewThreadDTO;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

final class ReviewDiscussions {
    private ReviewDiscussions() {}

    static WorkDiscussionsDTO read(
            List<Reply> latest, ScmReferences.Page page, long serverId, ScmLinks links, Visible work, int limit) {
        var grouped = latest.stream()
                .limit(limit)
                // A comment whose discussion is not known yet stands for itself.
                .collect(Collectors.groupingBy(
                        reply -> reply.threadId() == null ? "comment:" + reply.id() : reply.threadId(),
                        LinkedHashMap::new,
                        Collectors.toList()));
        var threads = grouped.entrySet().stream()
                .map(thread -> {
                    var rows = thread.getValue();
                    var first = rows.getFirst();
                    var root = rows.reversed().stream()
                            .filter(Reply::root)
                            .findFirst()
                            .orElse(null);
                    var comments = rows.reversed().stream()
                            .map(row -> new WorkReplyDTO(
                                    Long.toString(row.id()),
                                    page.person(
                                            serverId,
                                            row.author().id(),
                                            row.author().login(),
                                            row.author().name(),
                                            row.author().avatar(),
                                            row.author().url()),
                                    row.at(),
                                    plain(row.body()),
                                    links.comment(work, row.url())))
                            .toList();
                    return new WorkReviewThreadDTO(
                            thread.getKey(),
                            first.resolved(),
                            first.outdated(),
                            root == null ? null : anchor(root),
                            comments);
                })
                .toList();
        return new WorkDiscussionsDTO(latest.size() > limit, threads);
    }

    static @Nullable WorkAnchorDTO anchor(Reply row) {
        var path = row.path();
        var side = row.side();
        if (path == null || path.isBlank() || side == null || !(side.equals("LEFT") || side.equals("RIGHT")))
            return null;
        var current = row.line();
        boolean original = current == null || current <= 0;
        var sha = original ? row.originalSha() : row.sha();
        var line = original ? row.originalLine() : current;
        if (line == null || line <= 0 || sha == null || !sha.matches("[0-9a-fA-F]{40}|[0-9a-fA-F]{64}")) return null;
        var start = original ? row.originalStartLine() : row.startLine();
        if (start != null && (start <= 0 || start > line || !side.equals(row.startSide()))) start = null;
        return new WorkAnchorDTO(plain(path), sha, WorkAnchorDTO.WorkAnchorSide.valueOf(side), line, start, original);
    }
}
