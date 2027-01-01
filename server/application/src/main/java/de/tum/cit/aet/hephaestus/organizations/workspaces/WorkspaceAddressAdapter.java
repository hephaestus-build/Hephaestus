package de.tum.cit.aet.hephaestus.organizations.workspaces;

import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.WorkspaceAddress;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import java.net.URI;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Emergency links stay on the first host where the administrator signed in. */
@Component
class WorkspaceAddressAdapter implements WorkspaceAddress {
    private final String webappUrl;

    WorkspaceAddressAdapter(@Value("${hephaestus.webapp.url}") String webappUrl) {
        this.webappUrl = webappUrl.trim().replaceAll("/+$", "");
    }

    @Override
    public String of(String workspaceSlug) {
        var address = workspaceSlug.startsWith("~")
                ? webappUrl
                : OrganizationContext.publicAddress(URI.create(webappUrl)).toString();
        return address + "/w/" + workspaceSlug;
    }
}
