package de.tum.cit.aet.hephaestus.evaluation.cases;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure.Request;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * An explanation is a text of its author. It goes with its author, also from the case of another admin, and the expected
 * answer stays. What it quotes of somebody else stays too.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class ExpectationText implements TextErasure.Store {
    private final OwnerScope owners;
    private final ConversationContextLocks context;
    private final CaseExpectationRepository expectations;

    @Override
    public Set<String> tables() {
        return Set.of("case_expectation");
    }

    @Override
    @Transactional(readOnly = true)
    public void collect(Request request, Consumer<String> words) {
        var account = request.person().accountId();
        if (account == null) return;
        owners.ofWorkspaceJob(request.workspaceId());
        try (var originals = expectations.authoredWords(request.workspaceId(), account)) {
            originals.forEach(words);
        }
    }

    @Override
    @Transactional
    public long replace(Request request, UnaryOperator<String> redact) {
        var account = request.person().accountId();
        if (account == null) return 0;
        long ws = request.workspaceId();
        owners.ofWorkspaceJob(ws);
        context.exclude(List.of(ws));
        return expectations.eraseExplanationsOf(ws, account);
    }
}
