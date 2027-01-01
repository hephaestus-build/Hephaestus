package de.tum.cit.aet.hephaestus.context.integrations.git.commit;

/**
 * The commit addresses of one provider, or of tools of no provider, that name no person. Every rule applies to every
 * repository, because a repository can hold commits that were made on another provider. Each address arrives in lower
 * case.
 */
public interface CommitAddressRules {
    /** Whether this is the committer of a commit that somebody made on the provider's website: the server. */
    boolean isWebCommitter(String address);

    /** Whether an app or a tool writes this address. */
    boolean isTool(String address);
}
