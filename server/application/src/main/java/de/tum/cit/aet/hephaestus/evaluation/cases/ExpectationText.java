package de.tum.cit.aet.hephaestus.evaluation.cases;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure.Request;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Keep the expected answer when its explanation contains the words of a person who left. */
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
        long ws = request.workspaceId();
        owners.ofWorkspaceJob(ws);
        context.exclude(List.of(ws));
        List<UUID> ids;
        try (var rows = expectations.explanations(ws)) {
            ids = rows.filter(row -> !row.getWords().equals(redact.apply(row.getWords())))
                    .map(CaseExpectationRepository.Explanation::getId)
                    .toList();
        }
        return ids.isEmpty() ? 0 : expectations.eraseExplanations(ws, ids);
    }
}
