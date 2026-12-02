package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.core.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.core.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import java.util.Optional;
import java.util.OptionalLong;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The local authority of a mentor admission: the account generation, then the workspace generation for a workspace
 * scope, each read under the row lock that its narrowing writers take. Capture and recheck take the same guards in the
 * same order, account before workspace, and lock nothing else. A lock never waits: a writer that holds one fails the
 * caller's transaction, which rolls back and retries; only a missing or a stale proof denies.
 *
 * <p>An app audience has no connection, no local reader policy and no personal grant: a stamp with another reader or
 * consent epoch is refused, because neither record exists. A Slack scope captures nothing
 * until its binding guard lands, so a Slack question opens no request.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class LocalMentorAuthorization implements MentorAuthorization {
    private final AccountGenerations accounts;
    private final AuthorityGenerations workspaces;

    @Override
    public Optional<ScopeStamp> captureApp(long verifiedAccountId, Audience audience, @Nullable Long workWorkspaceId) {
        if (!isApp(audience)) return Optional.empty();
        OptionalLong account = accounts.holdActive(verifiedAccountId);
        if (account.isEmpty()) return Optional.empty();
        AuthorityScope authority;
        if (workWorkspaceId == null) {
            authority = new AuthorityScope.Personal();
        } else {
            OptionalLong workspace = workspaces.holdMember(workWorkspaceId, verifiedAccountId);
            if (workspace.isEmpty()) return Optional.empty();
            authority = new AuthorityScope.Workspace(workWorkspaceId, workspace.getAsLong());
        }
        return Optional.of(new ScopeStamp(
                verifiedAccountId, account.getAsLong(), ScopeStamp.NO_READER_POLICY, ScopeStamp.NO_GRANT, authority));
    }

    @Override
    public Optional<ScopeStamp> captureSlack(VerifiedActor actor, Binding binding, Audience audience) {
        return Optional.empty();
    }

    @Override
    public boolean isCurrent(ScopeStamp stamp, Audience audience) {
        return switch (stamp.authority()) {
            case AuthorityScope.Personal() -> currentApp(stamp, audience);
            case AuthorityScope.Workspace(long workspace, long generation) ->
                currentApp(stamp, audience) && held(workspaces.holdMember(workspace, stamp.accountId()), generation);
            case AuthorityScope.Slack _ -> false;
        };
    }

    /** The account guard comes first, as in every capture, so two rechecks never wait on each other. */
    private boolean currentApp(ScopeStamp stamp, Audience audience) {
        return isApp(audience)
                && stamp.readerEpoch() == ScopeStamp.NO_READER_POLICY
                && stamp.consentEpoch() == ScopeStamp.NO_GRANT
                && held(accounts.holdActive(stamp.accountId()), stamp.accountGeneration());
    }

    private static boolean isApp(Audience audience) {
        return audience.transport() == Transport.APP && audience.connectionId() == null;
    }

    private static boolean held(OptionalLong current, long stamped) {
        return current.isPresent() && current.getAsLong() == stamped;
    }
}
