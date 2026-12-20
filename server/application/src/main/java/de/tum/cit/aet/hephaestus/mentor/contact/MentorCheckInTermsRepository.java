package de.tum.cit.aet.hephaestus.mentor.contact;

import de.tum.cit.aet.hephaestus.mentor.runtime.MentorCheckIn;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;

/** The terms of a person's check-in that a contact decision reads. {@code CheckIns} owns every check-in write. */
@WorkspaceAgnostic("A check-in belongs to the account and has no workspace; row-level security scopes it")
interface MentorCheckInTermsRepository extends Repository<MentorCheckIn, UUID> {
    /** The terms of the account's check-in, or none when it does not exist or another account owns it. */
    @Query("""
            SELECT new de.tum.cit.aet.hephaestus.mentor.contact.MentorCheckInTermsRepository$Terms(c.state, c.timeZone)
            FROM MentorCheckIn c WHERE c.accountId = :account AND c.id = :id
            """)
    Optional<Terms> find(@Param("account") long account, @Param("id") UUID id);

    /** Whether a check-in is in force, and the zone the person agreed it in. */
    record Terms(MentorCheckIn.State state, String timeZone) {}
}
