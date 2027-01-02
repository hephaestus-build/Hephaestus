package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.context.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.mockito.Mockito;

/** The address row of an instance in memory, for a test without a database. It starts with this server's address. */
public final class InstanceWebhooksFixture implements InstanceWebhooks {
    /** For callers that only ask for permission, including a hold that starts between two requests. */
    public static InstanceWebhooks changesWhen(BooleanSupplier allowed) {
        InstanceWebhooks instance = Mockito.mock();
        Mockito.lenient().when(instance.providerChangesAllowed()).thenAnswer(call -> allowed.getAsBoolean());
        return instance;
    }

    private final PublicApiUrls urls;
    private @Nullable String stored;
    private boolean confirmed;
    private boolean held;

    public InstanceWebhooksFixture(PublicApiUrls urls) {
        this.urls = urls;
        this.stored = own();
    }

    /** As after an upgrade that finds a recorded webhook. */
    public void becomeUndecided() {
        stored = null;
    }

    /** As in a copy of the database of the instance at {@code address}. */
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
