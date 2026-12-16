package de.tum.cit.aet.hephaestus.core.auth.provider;

/** One instance app. The operator fixes both origins and an administrator can rotate its credentials. */
record FigmaApp(String origin, String apiOrigin) {
    static final String ID = "figma";
    static final String SCOPES = "current_user:read file_content:read file_versions:read";

    boolean accepts(LoginProvider provider) {
        return !origin.isEmpty()
                && ID.equals(provider.getRegistrationId())
                && origin.equals(provider.getBaseUrl())
                && SCOPES.equals(provider.getScopes());
    }
}
