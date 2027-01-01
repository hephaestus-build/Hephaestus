package de.tum.cit.aet.hephaestus.context.integrations.git.access;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;

import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitAccess;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitCredential;
import de.tum.cit.aet.hephaestus.context.integrations.git.connections.GitRefusal;
import java.util.function.Supplier;
import org.eclipse.jgit.transport.CredentialItem;
import org.eclipse.jgit.transport.CredentialsProvider;
import org.eclipse.jgit.transport.URIish;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.jspecify.annotations.Nullable;

/** Git credentials for a test, and what a server receives from one. */
public final class GitCredentialFixtures {
    private GitCredentialFixtures() {}

    /** A credential for a test in which the server refuses nothing. */
    public static final GitCredential NOTHING = credential(null, () -> GitRefusal.Reason.UNKNOWN);

    public static GitCredential signIn(String token) {
        return signIn(token, GitRefusal.Reason.UNKNOWN);
    }

    /** @param refusal what the provider's API says once the Git server refused the token */
    public static GitCredential signIn(String token, GitRefusal refusal) {
        return signIn(token, () -> refusal);
    }

    /** @param refusal runs when the Git server refused the token, as the question to the provider's API does */
    public static GitCredential signIn(String token, Supplier<GitRefusal> refusal) {
        return credential(new UsernamePasswordCredentialsProvider("oauth2", token), refusal);
    }

    private static GitCredential credential(@Nullable CredentialsProvider signIn, Supplier<GitRefusal> refusal) {
        return new GitCredential() {
            @Override
            public @Nullable CredentialsProvider signIn() {
                return signIn;
            }

            @Override
            public GitRefusal afterRefusal() {
                return refusal.get();
            }
        };
    }

    /** The credential of this access. Fails when the access has none. */
    public static GitCredential granted(GitAccess access) {
        assertThat(access).isInstanceOf(GitAccess.Granted.class);
        return ((GitAccess.Granted) access).credential();
    }

    /** The token that Git sends, or null when it signs in with nothing. */
    public static @Nullable String sentToken(GitCredential credential) {
        var signIn = credential.signIn();
        if (signIn == null) return null;
        var password = new CredentialItem.Password();
        assertThat(signIn.get(new URIish(), password)).isTrue();
        return new String(password.getValue());
    }

    /** A Mockito argument: the credential that sends this token. */
    public static GitCredential signsInWith(String token) {
        return argThat(credential -> credential != null && token.equals(sentToken(credential)));
    }
}
