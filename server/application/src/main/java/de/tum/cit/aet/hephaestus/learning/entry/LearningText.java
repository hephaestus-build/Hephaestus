package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryRepository.Words;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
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
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * An outcome, an activity or a resource can quote somebody. Its text belongs to the workspace and stays after the erasure
 * of its author, so it is no original here. The words of the instance catalog are copies of nobody.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class LearningText implements TextErasure.Store {
    private static final String ERASED = "[erased]";

    private final LearningEntryRepository entries;
    private final OwnerScope owners;
    private final WorkspaceLocks workspaces;
    private final ConversationContextLocks context;

    @Override
    public Set<String> tables() {
        return Set.of("learning_entry_version");
    }

    /** An author took part in the workspace, so the other stores look for the name. */
    @Override
    @Transactional(readOnly = true)
    public void collect(Request request, Consumer<String> words) {
        var account = request.person().accountId();
        if (account == null) return;
        owners.ofWorkspaceJob(request.workspaceId());
        if (entries.hasAuthor(request.workspaceId(), account)) words.accept("");
    }

    @Override
    @Transactional
    public long replace(Request request, UnaryOperator<String> redact) {
        long workspace = request.workspaceId();
        owners.ofWorkspaceJob(workspace);
        workspaces.holdForErasure(List.of(workspace));
        context.exclude(List.of(workspace));
        long changed = 0;
        for (var before : entries.lockOwnWords(workspace)) {
            var after = new Words(
                    before.version(),
                    redacted(before.name(), 128, redact),
                    redacted(before.summary(), 300, redact),
                    optional(before.page(), 12_000, redact),
                    optional(before.doneWhen(), 300, redact));
            if (after.equals(before)) continue;
            entries.eraseWords(workspace, after);
            changed++;
        }
        return changed;
    }

    private static @Nullable String optional(@Nullable String text, int length, UnaryOperator<String> redact) {
        return text == null ? null : redacted(text, length, redact);
    }

    /** The mark can be longer than the words. A text that no longer fits its column goes as a whole. */
    private static String redacted(String text, int length, UnaryOperator<String> redact) {
        var result = redact.apply(text);
        return result.codePointCount(0, result.length()) <= length ? result : ERASED;
    }
}
