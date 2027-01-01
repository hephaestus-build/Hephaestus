package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import de.tum.cit.aet.hephaestus.context.connections.contract.FirstRepository;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** An installation of the GitHub App as GitHub reported it. */
public record InstallationData(
        long installationId,
        @Nullable Long accountId,
        @Nullable String accountLogin,
        GitHubAccountType accountType,
        @Nullable String avatarUrl,
        List<FirstRepository> repositories,
        @Nullable String managementUrl) {}
