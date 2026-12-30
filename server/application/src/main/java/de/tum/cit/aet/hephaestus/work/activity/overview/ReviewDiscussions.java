package de.tum.cit.aet.hephaestus.work.activity.overview;

import static de.tum.cit.aet.hephaestus.work.spi.EvidenceReader.plain;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.work.activity.overview.ScmWorkDetailRepository.Reply;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmLinks;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmReferences;
import de.tum.cit.aet.hephaestus.work.spi.WorkDiscussionsDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkDiscussionsDTO.WorkAnchorDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkDiscussionsDTO.WorkReplyDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkDiscussionsDTO.WorkReviewThreadDTO;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;

final class ReviewDiscussions {
    private ReviewDiscussions() {}

    static WorkDiscussionsDTO read(
            List<Reply> latest, ScmReferences.Page page, long providerId, ScmLinks links, Visible work, int limit) {
        var grouped = latest.stream()
                .limit(limit)
                .collect(Collectors.groupingBy(Reply::threadId, LinkedHashMap::new, Collectors.toList()));
        var threads = grouped.values().stream()
                .map(rows -> {
                    var first = rows.getFirst();
                    var root = rows.reversed().stream()
                            .filter(Reply::root)
                            .findFirst()
                            .orElse(null);
                    var comments = rows.reversed().stream()
                            .map(row -> new WorkReplyDTO(
                                    Long.toString(row.id()),
                                    page.person(
                                            providerId,
                                            row.authorId(),
                                            row.login(),
                                            row.name(),
                                            row.avatar(),
                                            row.profile()),
                                    row.at(),
                                    plain(row.body()),
                                    links.comment(work, row.url())))
                            .toList();
                    return new WorkReviewThreadDTO(
                            Long.toString(first.threadId()),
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
        boolean original = row.line() <= 0;
        var sha = original ? row.originalSha() : row.sha();
        int line = original ? row.originalLine() : row.line();
        if (line <= 0 || sha == null || !sha.matches("[0-9a-fA-F]{40}|[0-9a-fA-F]{64}")) return null;
        var start = original ? row.originalStartLine() : row.startLine();
        if (start != null && (start <= 0 || start > line || !side.equals(row.startSide()))) start = null;
        return new WorkAnchorDTO(plain(path), sha, WorkAnchorDTO.WorkAnchorSide.valueOf(side), line, start, original);
    }
}
