package de.tum.cit.aet.hephaestus.connections.provider.gitlab;

/** The GitLab instance that the operator configured. Every GitLab connection of this deployment is to it. */
@FunctionalInterface
public interface GitLabInstance {
    /**
     * The address exactly as the operator configured it: it can end with a slash, and it is blank when only keyed login
     * providers have an address.
     */
    String defaultServerUrl();
}
