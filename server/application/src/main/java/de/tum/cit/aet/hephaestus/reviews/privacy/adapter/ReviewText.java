package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure.Request;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.checks.AnswerText;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckErasureCause;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewRepository;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Withdraw the Check and its feedback together. Editing a quote would invalidate the proof of the Finding. What a person
 * wrote about a Check only tells the words to look for: it goes with its author, and the text of another person stays.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class ReviewText implements TextErasure.Store {
    private final OwnerScope owners;
    private final ConversationContextLocks context;
    private final PracticesPrivacyRepository rows;
    private final ReviewNotes responses;
    private final ReviewRepository reviews;
    private final DerivedCheckEraser eraser;
    private final AnswerText answers;

    @Override
    public Set<String> tables() {
        var tables = new HashSet<>(AnswerText.tables());
        tables.addAll(Set.of("review_check", "finding", "evidence", "check_mark", responses.table()));
        return tables;
    }

    @Override
    @Transactional(readOnly = true)
    public void collect(Request request, Consumer<String> words) {
        var account = request.person().accountId();
        owners.ofWorkspaceJob(request.workspaceId());
        answers.writtenBy(request.workspaceId(), account, request.person().identities(), words);
        if (account == null) return;
        try (var originals = rows.authoredWords(request.workspaceId(), account)) {
            originals.forEach(words);
        }
        try (var originals = responses.authoredWords(request.workspaceId(), account)) {
            originals.forEach(words);
        }
    }

    @Override
    @Transactional
    public long replace(Request request, UnaryOperator<String> redact) {
        long ws = request.workspaceId();
        owners.ofWorkspaceJob(ws);
        context.exclude(List.of(ws));
        var affected = new TreeSet<>(Comparator.comparing(UUID::toString));
        var checks = new HashSet<UUID>();
        try (var copies = rows.checkText(ws)) {
            copies.forEach(row -> {
                var words = row.getWords();
                if (!words.equals(redact.apply(words))) {
                    affected.add(row.getReviewId());
                    checks.add(row.getCheckId());
                }
            });
        }
        for (var id : affected) reviews.lockByIdAndWorkspaceId(id, ws);
        long removed = checks.isEmpty() ? 0 : eraser.erase(ws, List.copyOf(checks), CheckErasureCause.WITHDRAWAL);
        return removed + answers.replace(ws, redact);
    }
}
