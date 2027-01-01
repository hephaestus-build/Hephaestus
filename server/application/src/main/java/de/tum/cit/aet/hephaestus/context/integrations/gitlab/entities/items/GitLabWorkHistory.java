package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabWorkRows.account;
import static de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabWorkRows.type;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkHistory;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkRows.Account;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** What happened to an issue or a merge request of GitLab, for its page. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class GitLabWorkHistory implements ToolWorkHistory {
    private final GitLabWorkRowsRepository rows;

    @Override
    public List<Event> history(ItemKind kind, long sourceId, int offset, int maximum) {
        return rows.history(type(kind), List.of(sourceId), offset, maximum).stream()
                .map(row -> new Event(
                        row.id(),
                        row.kind(),
                        row.at(),
                        account(row.actorId(), row.login(), row.name(), row.avatar(), row.profile()),
                        row.body(),
                        row.path(),
                        row.line(),
                        row.threadId(),
                        row.decision(),
                        row.url()))
                .toList();
    }

    @Override
    public List<Reply> replies(long sourceId, int maximum) {
        return rows.replies(sourceId, maximum).stream()
                .map(row -> new Reply(
                        row.threadId(),
                        row.resolved(),
                        row.outdated(),
                        row.id(),
                        row.at(),
                        row.body(),
                        row.url(),
                        new Account(row.authorId(), row.login(), row.name(), row.avatar(), row.profile()),
                        row.root(),
                        row.path(),
                        row.side(),
                        null,
                        row.sha(),
                        row.line(),
                        null,
                        null,
                        null,
                        null))
                .toList();
    }
}
