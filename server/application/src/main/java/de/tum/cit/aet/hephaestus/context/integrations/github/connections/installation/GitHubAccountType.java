package de.tum.cit.aet.hephaestus.context.integrations.github.connections.installation;

import io.swagger.v3.oas.annotations.media.Schema;

/** The kind of account that an installation is on. */
@Schema(name = "GitHubAccountType")
public enum GitHubAccountType {
    USER,
    ORGANIZATION,
}
