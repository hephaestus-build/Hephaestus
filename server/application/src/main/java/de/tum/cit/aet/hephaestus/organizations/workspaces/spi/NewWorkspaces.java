package de.tum.cit.aet.hephaestus.organizations.workspaces.spi;

/** Workspaces that a person creates. Each write joins the transaction of its caller. */
public interface NewWorkspaces {
    /** Enforces the passkey policy before the workspace is created. */
    void requireCreationPasskey();

    /** Checks the owner again under the copy fence, before the first write. */
    long createForPerson(String slug, String name, long owner);
}
