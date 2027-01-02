package de.tum.cit.aet.hephaestus.platform.tenancy;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.util.UriComponentsBuilder;

/** The organization selected from the installation's directory before a request or job starts. */
public record OrganizationContext(long id, String host, boolean first, boolean suspended) {
    public OrganizationContext(long id, String host, boolean first) {
        this(id, host, first, false);
    }

    public static boolean privacyOnly() {
        return CURRENT.isBound() && CURRENT.get().suspended();
    }

    private static final ScopedValue<OrganizationContext> CURRENT = ScopedValue.newInstance();

    public OrganizationContext {
        if (id <= 0 || !validHost(host)) throw new IllegalArgumentException("Invalid organization");
    }

    public static boolean validHost(String host) {
        if (host.isEmpty()
                || host.length() > 253
                || host.endsWith(".")
                || !host.equals(host.toLowerCase(Locale.ROOT))) {
            return false;
        }
        try {
            return host.equals(URI.create("https://" + host).getHost());
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    public static Optional<OrganizationContext> current() {
        return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
    }

    public ScopedValue.Carrier bind() {
        if (CURRENT.isBound() && !CURRENT.get().equals(this)) {
            throw new IllegalStateException("Cannot switch organizations inside a request or job");
        }
        return ScopedValue.where(CURRENT, this);
    }

    /** Enrollment and emergency administration enter the target from the first host before opening a transaction. */
    public ScopedValue.Carrier fromFirstHost() {
        if (first
                || !CURRENT.isBound()
                || !CURRENT.get().first()
                || CURRENT.get().id() == id
                || TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException("Start administration on the first host before opening a transaction");
        }
        return ScopedValue.where(CURRENT, this);
    }

    /** Outside a request or job, deployment settings name the installation itself. */
    public static URI publicAddress(URI configured) {
        return current().map(scope -> scope.address(configured)).orElse(configured);
    }

    public URI address(URI configured) {
        return UriComponentsBuilder.fromUri(configured).host(host).build(true).toUri();
    }
}
