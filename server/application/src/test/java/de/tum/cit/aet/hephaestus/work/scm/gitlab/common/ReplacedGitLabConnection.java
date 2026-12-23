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
 * A workspace whose GitLab connection is replaced by one on another server after each read, so a request is right only
 * when its server and its token come from the same read.
 */
public final class ReplacedGitLabConnection {
    private final GitLabTokenService tokens;
    private final List<String> requests = new CopyOnWriteArrayList<>();

    public ReplacedGitLabConnection(long workspaceId) {
        var reads = new AtomicInteger();
        var credentials = mock(SourceCredentials.class);
        when(credentials.withToken(workspaceId)).thenAnswer(call -> {
            int read = reads.incrementAndGet();
            return Optional.of(new SourceAccess(gitLab(read, 41L, server(read)), new BearerToken(token(read), null)));
        });
        tokens = new GitLabTokenService(credentials);
    }

    public GitLabTokenService tokens() {
        return tokens;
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

    /** What a request uses that takes both values from read number {@code read}. */
    public static String pair(int read) {
        return server(read) + " Bearer " + token(read);
    }

    public static String server(int read) {
        return "https://gitlab-" + read + ".example.test";
    }

    public static String token(int read) {
        return "token-" + read;
    }
}
