package de.tum.cit.aet.hephaestus.workspaces.contract;

import java.util.Optional;

public interface PublicActivity {
    /** An active team workspace that opted in, if the instance allows publication. */
    Optional<Published> published(String slug);

    record Published(long id, String displayName, boolean contributorsWithoutAccount, boolean allowSearchEngines) {}
}
