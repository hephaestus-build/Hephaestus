package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.IdentityRestriction;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

@WorkspaceAgnostic("Native identity restrictions survive account erasure")
public interface IdentityRestrictionRepository extends JpaRepository<IdentityRestriction, UUID> {}
