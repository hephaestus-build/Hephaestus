package de.tum.cit.aet.hephaestus.work.scm.gitlab.common;

import static de.tum.cit.aet.hephaestus.connections.connection.SourceConnectionFixtures.gitLab;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.connections.connection.SourceAccess;
import de.tum.cit.aet.hephaestus.connections.connection.SourceCredentials;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClient;

/**
 * A workspace whose GitLab connection is replaced by one on another server after the first read, so nothing may go out
 * for work that began before. The second connection stays: work that takes it for the first one does send its requests.
 */
public final class ReplacedGitLabConnection {
    private final SourceCredentials credentials = mock(SourceCredentials.class);
    private final List<String> requests = new CopyOnWriteArrayList<>();

    public ReplacedGitLabConnection(long workspaceId) {
        var reads = new AtomicInteger();
        when(credentials.withToken(workspaceId)).thenAnswer(call -> {
            int read = Math.min(reads.incrementAndGet(), 2);
            return Optional.of(new SourceAccess(gitLab(read, 41L, server(read)), new BearerToken(token(read), null)));
        });
    }

    public SourceCredentials credentials() {
        return credentials;
    }

    public GitLabTokenService tokens() {
        return new GitLabTokenService(credentials);
    }

    /** Records the server and the token of each request before {@code answers} gets it. */
    public WebClient.Builder recorded(WebClient.Builder answers) {
        return answers.filter((request, next) -> {
            requests.add("https://" + request.url().getHost() + " "
                    + request.headers().getFirst(HttpHeaders.AUTHORIZATION));
            return next.exchange(request);
        });
    }

    /** What each recorded request used, in order. */
    public List<String> requests() {
        return List.copyOf(requests);
    }

    public static String server(int read) {
        return "https://gitlab-" + read + ".example.test";
    }

    public static String token(int read) {
        return "token-" + read;
    }
}
