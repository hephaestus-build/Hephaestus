package de.tum.cit.aet.hephaestus.mentor.slack;

import de.tum.cit.aet.hephaestus.workspaces.contract.WorkspaceAddress;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnProperty(name = "hephaestus.integration.slack.enabled", havingValue = "true", matchIfMissing = false)
public class SlackHephaestusUiLinks {

    private final String webappUrl;
    private final WorkspaceAddress addresses;

    public SlackHephaestusUiLinks(@Value("${hephaestus.webapp.url:}") String webappUrl, WorkspaceAddress addresses) {
        this.webappUrl = normalize(webappUrl);
        this.addresses = addresses;
    }

    public String userSettingsUrl() {
        if (webappUrl.isBlank()) {
            return "";
        }
        return webappUrl + "/settings";
    }

    /**
     * The signed-in person's own conversation with Hephaestus in a workspace, the Ask Hephaestus page; empty when the
     * instance has no webapp address. It names no request, because the page cannot open one that was asked in Slack.
     */
    public String conversationUrl(String workspaceSlug) {
        return webappUrl.isBlank() ? "" : addresses.of(workspaceSlug) + "/conversation";
    }

    /** A message in the developer's Hephaestus conversation; empty when the instance has no webapp address. */
    public String conversationEntryUrl(String workspaceSlug, UUID entryId) {
        if (webappUrl.isBlank()) {
            return "";
        }
        return addresses.of(workspaceSlug) + "/conversation?entry=" + entryId;
    }

    private static String normalize(String url) {
        if (url == null) {
            return "";
        }
        return url.trim().replaceAll("/+$", "");
    }
}
