package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.connections.egress.InstallationWebhooks;
import de.tum.cit.aet.hephaestus.connections.egress.ProviderChangesQuery;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.platform.web.PublicApiUrls;
import org.jspecify.annotations.Nullable;

/** The address row of an installation in memory, for a test without a database. It starts with this server's address. */
public final class InstallationWebhooksFixture implements InstallationWebhooks, ProviderChangesQuery {
    private final PublicApiUrls urls;
    private @Nullable String stored;
    private boolean confirmed;
    private boolean held;

    public InstallationWebhooksFixture(PublicApiUrls urls) {
        this.urls = urls;
        this.stored = own();
    }

    /** As after an upgrade that finds a recorded webhook. */
    public void becomeUndecided() {
        stored = null;
    }

    /** As in a copy of the database of the installation at {@code address}. */
    public void belongTo(String address) {
        stored = address;
    }

    /** As after an instance admin confirmed the move to this server. */
    public void confirmMove() {
        stored = own();
        confirmed = true;
        held = false;
    }

    public void hold() {
        held = true;
    }

    public @Nullable String storedAddress() {
        return stored;
    }

    @Override
    public boolean providerChangesAllowed() {
        return !held && urls.hasOwnOrigin(stored);
    }

    @Override
    public boolean recognizes(@Nullable String url) {
        return urls.hasOwnOrigin(url) || (ScmOrigin.of(url).isPresent() && confirmed && providerChangesAllowed());
    }

    @Override
    public boolean isRemovable(@Nullable String url) {
        return urls.hasOwnOrigin(url) || (ScmOrigin.of(url).isPresent() && confirmed);
    }

    @Override
    public boolean isUndecided() {
        return !held && stored == null;
    }

    @Override
    public void decideBy(@Nullable String url) {
        if (isUndecided()) stored = ScmOrigin.of(url).orElse(null);
    }

    private String own() {
        return ScmOrigin.of(urls.originUri("").toString()).orElseThrow();
    }
}
