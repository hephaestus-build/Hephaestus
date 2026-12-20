package de.tum.cit.aet.hephaestus.workspaces.addresses;

/** The address of a workspace in the web app: a path on the instance host (ADR 0155). */
public final class WorkspaceAddresses {

    private WorkspaceAddresses() {}

    public static String of(String webappUrl, String workspaceSlug) {
        return webappUrl.replaceAll("/+$", "") + "/w/" + workspaceSlug;
    }
}
