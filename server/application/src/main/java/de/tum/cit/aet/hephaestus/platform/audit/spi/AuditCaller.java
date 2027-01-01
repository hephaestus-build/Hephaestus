package de.tum.cit.aet.hephaestus.platform.audit.spi;

import java.util.Optional;
import org.jspecify.annotations.Nullable;

/** The caller that the request has authenticated and the privileges it carries. */
public interface AuditCaller {
    ConfigAuditActor configurationActor(@Nullable Long emergencyAccessId);

    Optional<Long> accountId();

    boolean isOrganizationAdmin();

    boolean isSuperAdmin();
}
