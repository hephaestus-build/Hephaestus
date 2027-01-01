package de.tum.cit.aet.hephaestus.platform.tenancy;

/** Installation events have no workspace until a person connects the installation. */
public final class InstallationWork {
    private static final ScopedValue<Boolean> WORKER = ScopedValue.newInstance();

    private InstallationWork() {}

    public static ScopedValue.Carrier bind() {
        if (OrganizationContext.current().isPresent())
            throw new IllegalStateException("An installation worker starts outside an organization");
        return ScopedValue.where(WORKER, true);
    }

    public static boolean active() {
        return WORKER.isBound() && OrganizationContext.current().isEmpty();
    }
}
