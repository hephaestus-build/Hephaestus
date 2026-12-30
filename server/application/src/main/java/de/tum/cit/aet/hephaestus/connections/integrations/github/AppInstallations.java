package de.tum.cit.aet.hephaestus.connections.integrations.github;

import de.tum.cit.aet.hephaestus.platform.provider.SourceControlContract;
import java.util.List;
import java.util.Optional;

/**
 * What the provider says about this server's App and its installations. Each method asks the provider. A refusal or a
 * missing answer throws, and a refusal has the {@code WebClientResponseException} of the provider as the exception or
 * as a cause of it.
 */
@SourceControlContract
public interface AppInstallations {

    /** The login that the App writes with. */
    String appLogin();

    List<Long> ids();

    /** The installation that reaches the repository, or empty if none does. */
    Optional<Long> ofRepository(String fullName);

    /** Whether the installation still exists, also as a paused one. */
    boolean exists(long installationId);

    /** Whether the App has an installation on the account with this provider ID, which stays when the login changes. */
    boolean existsOnAccount(long accountId);

    /**
     * Whether the App has an installation on the personal account whose new installation reopens the closed workspace.
     * Without such an account the answer is no, and the provider is not asked.
     */
    boolean existsOnReopeningPerson(long workspaceId);
}
