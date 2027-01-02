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

/** A note belongs to its author. A saved input is pinned proof and cannot be edited in place. */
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
            changed += transactions.write(() -> {
                owners.ofJob(account);
                workspaces.holdForErasure(List.of(ws));
                context.exclude(List.of(ws));
                long count = 0;
                for (var id : cases.captureIds(ws, account)) {
                    var material = store.material(ws, account, id);
                    if (material.filter(text -> !text.equals(redact.apply(text)))
                            .isPresent()) {
                        if (cases.delete(ws, account, id)) count++;
                        continue;
                    }
                    var note = store.findDetails(ws, account, id).map(SavedCaseRepository.Details::note);
                    if (note.filter(text -> !text.equals(redact.apply(text))).isPresent())
                        count += store.updateNote(ws, account, id, "[erased]");
                }
                return count;
            });
        }
        return changed;
    }
}
