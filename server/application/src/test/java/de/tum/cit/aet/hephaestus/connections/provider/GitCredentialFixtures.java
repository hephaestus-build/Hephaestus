package de.tum.cit.aet.hephaestus.connections.provider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.argThat;

import org.eclipse.jgit.transport.CredentialItem;
import org.eclipse.jgit.transport.URIish;
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider;
import org.jspecify.annotations.Nullable;

/** Git credentials for a test, and what a server receives from one. */
public final class GitCredentialFixtures {
    private GitCredentialFixtures() {}

    public static GitCredential signIn(String token) {
        var signIn = new UsernamePasswordCredentialsProvider("oauth2", token);
        return () -> signIn;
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
