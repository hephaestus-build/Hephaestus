package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceAddress;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** The address of a workspace in the web app: a path on the instance host (ADR 0200). */
@Component
class WorkspaceAddressAdapter implements WorkspaceAddress {
    private final String webappUrl;

    WorkspaceAddressAdapter(@Value("${hephaestus.webapp.url}") String webappUrl) {
        this.webappUrl = webappUrl.trim().replaceAll("/+$", "");
    }

    @Override
    public String of(String workspaceSlug) {
        return webappUrl + "/w/" + workspaceSlug;
    }
}
