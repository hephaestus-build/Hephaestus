package de.tum.cit.aet.hephaestus.evaluation.cases;

import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure.Request;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * A note is a text of its author, so it keeps what it quotes. A saved input is a copy of the work and cannot be edited in
 * place, so a case whose input has the words of the person goes.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class CaseText implements TextErasure.Store {
    private final ReviewRequestTransactions transactions;
    private final OwnerScope owners;
    private final WorkspaceLocks workspaces;
    private final ConversationContextLocks context;
    private final SavedCaseRepository store;
    private final CaseRows cases;

    @Override
    public Set<String> tables() {
        return Set.of("evaluation_case");
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public void collect(Request request, Consumer<String> words) {
        var account = request.person().accountId();
        if (account == null) return;
        transactions
                .read(() -> {
                    owners.ofJob(account);
                    return store.notes(request.workspaceId(), account);
                })
                .forEach(words);
    }

    @Override
    @Transactional(propagation = Propagation.NEVER)
    public long replace(Request request, UnaryOperator<String> redact) {
        long ws = request.workspaceId();
        long changed = 0;
        for (var owner : cases.owners()) {
            if (owner.workspaceId() != ws) continue;
            long account = owner.accountId();
            // The lock on the trials of a case needs the workspace, and the case needs its owner.
            changed += transactions.writeOfWorkspace(ws, () -> {
                owners.ofJob(account);
                workspaces.holdForErasure(List.of(ws));
                context.exclude(List.of(ws));
                long count = 0;
                for (var id : cases.captureIds(ws, account)) {
                    var material = store.material(ws, account, id);
                    if (material.filter(text -> !text.equals(redact.apply(text)))
                                    .isPresent()
                            && cases.delete(ws, account, id)) count++;
                }
                return count;
            });
        }
        return changed;
    }
}
