package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubWorkRows.account;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubWorkRows.accountOrNone;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubWorkRows.type;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkHistory;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** What happened to an issue or a pull request of GitHub, for its page. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitHubWorkHistory implements ToolWorkHistory {
    private final GitHubWorkRowsRepository rows;

    @Override
    public List<Event> history(ItemKind kind, long sourceId, int offset, int maximum) {
        return rows.history(type(kind), sourceId, offset, maximum).stream()
                .map(row -> new Event(
                        row.getEventId(),
                        row.getKind(),
                        row.getAt(),
                        accountOrNone(row),
                        row.getBody(),
                        row.getPath(),
                        row.getLine(),
                        row.getThread(),
                        row.getDecision(),
                        row.getUrl()))
                .toList();
    }

    @Override
    public List<Reply> replies(long sourceId, int maximum) {
        return rows.replies(sourceId, maximum).stream()
                .map(row -> new Reply(
                        row.getThread(),
                        row.getResolved(),
                        row.getOutdated(),
                        row.getId(),
                        row.getCreatedAt(),
                        row.getBody(),
                        row.getHtmlUrl(),
                        account(row),
                        row.getRoot(),
                        row.getPath(),
                        row.getSide(),
                        row.getStartSide(),
                        row.getCommitId(),
                        row.getLine(),
                        row.getStartLine(),
                        row.getOriginalCommitId(),
                        row.getOriginalLine(),
                        row.getOriginalStartLine()))
                .toList();
    }
}
