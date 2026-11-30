package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.core.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.core.authority.spi.AccountGenerations;
import de.tum.cit.aet.hephaestus.core.authority.spi.AuthorityGenerations;
import de.tum.cit.aet.hephaestus.core.authority.spi.BindingGenerations;
import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.Audience;
import de.tum.cit.aet.hephaestus.mentor.spi.AuthorityScope;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.ScopeStamp;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import de.tum.cit.aet.hephaestus.mentor.spi.VerifiedActor;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The local authority of a mentor admission: the account generation, then the workspace generation for a workspace or
 * Slack scope, then the binding generation for a Slack scope, each read under the row lock that its narrowing writers
 * take. Capture and recheck take the same guards in that order and lock nothing else: never the connection or a source
 * row, which a Slack receive transaction can hold. A lock never waits: a writer that holds one fails the caller's
 * transaction, which rolls back and retries; only a missing or a stale proof denies.
 *
 * <p>No audience has a local reader policy or a personal grant yet: a stamp with another reader or consent epoch is
 * refused, because neither record exists. A Slack actor's exact link is checked at capture; a later unlink raises the
 * account generation, so the recheck needs only the generation.
 *
 * <p>A Slack recheck refuses one person without touching the others on the same connection. It compares that
 * person's account generation, which their unlink and every narrowing of their membership raise, and it requires a
 * current membership in an active workspace under the workspace guard. It never compares the workspace generation,
 * which another member's narrowing raises. The binding generation covers the whole connection, and the workspace
 * leaving active advances it, so a resume revives no Slack stamp.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class LocalMentorAuthorization implements MentorAuthorization {
    private static final String SLACK = "SLACK";

    private final AccountGenerations accounts;
    private final AuthorityGenerations workspaces;
    private final BindingGenerations bindings;
    private final GitProviderRegistry providers;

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
        return Optional.of(stamp(verifiedAccountId, account.getAsLong(), authority));
    }

    /** The link is read for the binding's exact team, as the transport resolved the actor. */
    @Override
    public Optional<ScopeStamp> captureSlack(VerifiedActor actor, Binding binding, Audience audience) {
        @Nullable Long linked = actor.linkedAccountId();
        if (linked == null
                || actor.nativeActorId().isBlank()
                || binding.teamId().isBlank()
                || !isSlack(audience, binding.connectionId())) return Optional.empty();
        Optional<Long> provider = PersonSourceNamespace.from(SLACK, null)
                .flatMap(namespace -> providers.findProviderId(SLACK, namespace.serverUrl()));
        if (provider.isEmpty()) return Optional.empty();
        OptionalLong account = accounts.holdLinked(linked, provider.get(), actor.nativeActorId(), binding.teamId());
        if (account.isEmpty()) return Optional.empty();
        OptionalLong workspace = workspaces.holdMember(binding.workspaceId(), linked);
        if (workspace.isEmpty()) return Optional.empty();
        var held = bindings.holdActive(binding.workspaceId(), binding.connectionId())
                .filter(guard -> guard.teamId().equals(binding.teamId()));
        if (held.isEmpty()) return Optional.empty();
        return Optional.of(stamp(
                linked,
                account.getAsLong(),
                new AuthorityScope.Slack(
                        binding.workspaceId(),
                        binding.connectionId(),
                        held.get().generation(),
                        actor.nativeActorId())));
    }

    @Override
    public boolean isCurrent(ScopeStamp stamp, Audience audience) {
        if (stamp.readerEpoch() != ScopeStamp.NO_READER_POLICY || stamp.consentEpoch() != ScopeStamp.NO_GRANT) {
            return false;
        }
        return switch (stamp.authority()) {
            case AuthorityScope.Personal() -> isApp(audience) && currentAccount(stamp);
            case AuthorityScope.Workspace(long workspace, long generation) ->
                isApp(audience) && currentAccount(stamp) && currentMember(stamp, workspace, generation);
            case AuthorityScope.Slack slack ->
                isSlack(audience, slack.bindingId())
                        && currentAccount(stamp)
                        && workspaces
                                .holdMember(slack.workspaceId(), stamp.accountId())
                                .isPresent()
                        && bindings.holdActive(slack.workspaceId(), slack.bindingId())
                                .filter(guard -> guard.generation() == slack.bindingGeneration())
                                .isPresent();
        };
    }

    /** The account guard comes first, as in every capture, so two rechecks never wait on each other. */
    private boolean currentAccount(ScopeStamp stamp) {
        return held(accounts.holdActive(stamp.accountId()), stamp.accountGeneration());
    }

    private boolean currentMember(ScopeStamp stamp, long workspace, long generation) {
        return held(workspaces.holdMember(workspace, stamp.accountId()), generation);
    }

    private static ScopeStamp stamp(long account, long accountGeneration, AuthorityScope authority) {
        return new ScopeStamp(account, accountGeneration, ScopeStamp.NO_READER_POLICY, ScopeStamp.NO_GRANT, authority);
    }

    private static boolean isApp(Audience audience) {
        return audience.transport() == Transport.APP && audience.connectionId() == null;
    }

    private static boolean isSlack(Audience audience, long connectionId) {
        return audience.transport() == Transport.SLACK && Objects.equals(audience.connectionId(), connectionId);
    }

    private static boolean held(OptionalLong current, long stamped) {
        return current.isPresent() && current.getAsLong() == stamped;
    }
}
