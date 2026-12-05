package de.tum.cit.aet.hephaestus.integration.scm.domain.commit;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * Whether a commit actor that a provider names is an erased person (#6189): by its account id, or, for an actor
 * without an account, by the account id in its numeric GitHub noreply address. The check reads the provider of the
 * commit's repository. The database triggers refuse an erased link too; this check also keeps the person's commit text
 * from being written again.
 */
@Component
@RequiredArgsConstructor
public class ErasedCommitActors {
    private final CommitRepository commits;

    public boolean erased(long commitId, @Nullable Long nativeUserId, @Nullable String email) {
        Long subject = nativeUserId != null
                ? nativeUserId
                : email == null ? null : CommitAuthorResolver.extractNativeIdFromNoreply(email);
        return subject != null && Boolean.TRUE.equals(commits.nativeUserErased(commitId, subject));
    }
}
