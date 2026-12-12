package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.ReplyCoverage;
import de.tum.cit.aet.hephaestus.mentor.spi.ReplyCoverageRestore;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Rebuilds a person's reply coverage from the posts that a restore check found (V6). Per source key, in ascending
 * order: it locks the question's request, withdraws an unsent answer with another key, deletes that key's unposted row,
 * writes the found post's row, and ends the request {@code ALREADY_ANSWERED}. While another transition holds an
 * attempt of the request, the next claim ends it instead. It locks no outbox action, and no other
 * request changes: each question is its own request.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class ReplyCoverageRestorer implements ReplyCoverageRestore {
    private final OwnerScope owners;
    private final MentorAttempts attempts;
    private final MentorEffects effects;
    private final ReplyCoverage coverage;
    private final ReplyCoverageRepository coverageRows;

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public Map<String, Restored> restoreCoverage(long workspaceId, long accountId, List<Covered> covered) {
        owners.ofJob(accountId);
        // One post covers one source once; the first entry of a repeated key stands.
        var ordered = new TreeMap<String, Covered>();
        for (Covered entry : covered) ordered.putIfAbsent(entry.sourceKey(), entry);
        var outcomes = new LinkedHashMap<String, Restored>();
        for (Covered entry : ordered.values()) outcomes.put(entry.sourceKey(), restore(workspaceId, accountId, entry));
        return outcomes;
    }

    private Restored restore(long workspace, long account, Covered entry) {
        // slack:<team>:<channel>:<ts>. A channel id names its team's channel, so the channel and the ts find the
        // question.
        String[] parts = entry.sourceKey().split(":", -1);
        if (parts.length != 4 || !parts[0].equals("slack")) {
            throw new IllegalArgumentException("A Slack source key is slack:<team>:<channel>:<ts>");
        }
        @Nullable
        UUID request = coverageRows
                .lockQuestion(account, workspace, parts[2], parts[3])
                .orElse(null);
        if (request == null) return Restored.GONE;
        boolean withdrawn = false;
        Optional<String> other =
                coverageRows.findKey(workspace, entry.sourceKey()).filter(key -> !key.equals(entry.deliveryKey()));
        if (other.isPresent()) {
            switch (effects.withdrawAnswer(account, other.get())) {
                case SENT -> {
                    return Restored.DUPLICATE;
                }
                case WITHDRAWN -> withdrawn = true;
                case NONE -> {}
            }
            if (!coverage.uncover(workspace, entry.sourceKey(), other.get())) return Restored.DUPLICATE;
        }
        var source = new ReplyCoverage.Source(entry.sourceKey(), account, request);
        if (coverage.recoverPosted(workspace, entry.deliveryKey(), entry.postTs(), source)
                == ReplyCoverage.Recovery.CONFLICT) {
            throw new IllegalStateException("Coverage changed while the question's request was locked.");
        }
        if (attempts.endAnsweredElsewhere(account, request, withdrawn)) effects.restoredAnswered(account, request);
        return Restored.RESTORED;
    }
}
