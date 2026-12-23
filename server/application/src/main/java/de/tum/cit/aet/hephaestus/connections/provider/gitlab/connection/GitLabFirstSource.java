package de.tum.cit.aet.hephaestus.connections.provider.gitlab.connection;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionProvisioning;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.CurrentAccountUsers;
import de.tum.cit.aet.hephaestus.workspaces.RepositorySelection;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** A GitLab group, read with a token. The workspace follows all of its projects, or only the chosen ones. */
@Component
@RequiredArgsConstructor
class GitLabFirstSource implements FirstSource {
    private final ConfiguredGitLabInstance instance;
    private final CurrentAccountUsers accounts;
    private final SelectedRepositoryVerifier groups;
    private final ConnectionProvisioning connect;

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.GITLAB;
    }

    @Override
    public boolean findsAccountById() {
        return true;
    }

    @Override
    public Confirmed confirm(Request request) {
        String serverUrl = instance.require(request.serverUrl());
        // A person chose the group earlier, by its ID. Its path can belong to another group since then.
        Long groupId = request.accountId();
        SelectedRepositoryVerifier.Account group = groupId == null
                ? groups.account(request.token(), serverUrl, request.account())
                : groups.account(request.token(), serverUrl, groupId);
        Set<Long> chosen = request.repositoryIds();
        List<Repository> projects = chosen == null
                ? List.of()
                : groups.verify(request.token(), serverUrl, group.login(), chosen).stream()
                        .map(project -> new Repository(project.nativeId(), project.fullPath()))
                        .toList();
        return new Confirmed(
                serverUrl,
                group.login(),
                group.id(),
                // GitLab answered for a group, never for a person.
                AccountType.ORG,
                chosen == null ? RepositorySelection.ALL : RepositorySelection.SELECTED,
                projects);
    }

    /**
     * The link proves the person's account on this server. Sign-in records it, while only a sync mirrors the actor, so
     * the first workspace has a link and no actor. Two links leave the owner ambiguous.
     */
    @Override
    public void requireLinkedPerson(@Nullable String serverUrl) {
        var origin = ScmOrigin.of(instance.require(serverUrl));
        long links = accounts.providerLinks(IdentityProviderType.GITLAB.name()).stream()
                .filter(link -> ScmOrigin.serverUrl(link).equals(origin))
                .count();
        if (links != 1) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Connect exactly one GitLab account on this instance before creating a workspace.");
        }
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void attach(long workspaceId, Confirmed source, String token) {
        connect.withToken(
                workspaceId,
                new GitLabConfig(source.serverUrl(), source.accountId(), null),
                source.account(),
                token,
                "create-workspace-" + workspaceId);
    }
}
