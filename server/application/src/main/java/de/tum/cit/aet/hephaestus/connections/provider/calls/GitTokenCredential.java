package de.tum.cit.aet.hephaestus.connections.provider.calls;

import de.tum.cit.aet.hephaestus.connections.provider.GitAccess;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredential;
import de.tum.cit.aet.hephaestus.connections.provider.GitCredentialSource;
import de.tum.cit.aet.hephaestus.connections.provider.GitRefusal;
import java.net.URI;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** The token of a connection as Git sends it. */
public final class GitTokenCredential implements GitCredential {
    private final String token;
    private final String cloneUrl;
    private final Consumer<String> apiRead;
    private final Supplier<GitAccess> reload;
    private final Consumer<RuntimeException> checkFailure;

    /**
     * @param apiRead reads the repository at this path with the credential that the connection has then
     * @param source gave the token, and is asked again after a refusal
     */
    public GitTokenCredential(
            String token, String cloneUrl, Consumer<String> apiRead, GitCredentialSource source, long workspaceId) {
        this(token, cloneUrl, apiRead, () -> source.find(workspaceId, cloneUrl), _ -> {});
    }

    public GitTokenCredential(
            String token,
            String cloneUrl,
            Consumer<String> apiRead,
            Supplier<GitAccess> reload,
            Consumer<RuntimeException> checkFailure) {
        this.token = token;
        this.cloneUrl = cloneUrl;
        this.apiRead = apiRead;
        this.reload = reload;
        this.checkFailure = checkFailure;
    }

    @Override
    public CredentialsProvider signIn() {
        return new UsernamePasswordCredentialsProvider("oauth2", token);
    }

    @Override
    public GitRefusal afterRefusal() {
        var reason = reason();
        // After the read, because the read also drops an installation token that GitHub ended.
        return switch (reload.get()) {
            case GitAccess.Granted(GitTokenCredential now) when now.token.equals(token) -> reason;
            case GitAccess.Granted(GitCredential now) -> new GitRefusal.Renewed(now);
            case GitAccess.None _, GitAccess.Unavailable _ -> GitRefusal.Reason.UNKNOWN;
        };
    }

    private GitRefusal.Reason reason() {
        try {
            String path = URI.create(cloneUrl).getPath();
            apiRead.accept(path.substring(1, path.length() - ".git".length()));
            return GitRefusal.Reason.GIT_PERMISSION;
        } catch (WebClientResponseException.Unauthorized e) {
            return GitRefusal.Reason.CREDENTIAL;
        } catch (WebClientResponseException.Forbidden | WebClientResponseException.NotFound e) {
            return GitRefusal.Reason.REPOSITORY;
        } catch (RuntimeException e) {
            checkFailure.accept(e);
            return GitRefusal.Reason.UNKNOWN;
        }
    }
}
