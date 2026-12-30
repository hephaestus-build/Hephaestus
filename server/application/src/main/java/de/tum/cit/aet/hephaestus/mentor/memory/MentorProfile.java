package de.tum.cit.aet.hephaestus.mentor.memory;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@PersonOwned
@Table(name = "mentor_profile")
@NoArgsConstructor(access = AccessLevel.PROTECTED)
class MentorProfile {
    @Id
    private Long accountId;

    @Column(unique = true, nullable = false)
    private UUID recordId = UUID.randomUUID();

    private long revision;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private List<String> developmentAreas = List.of();

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false)
    private List<String> workPreferences = List.of();

    MentorProfile(long account) {
        accountId = account;
    }

    UUID recordId() {
        return recordId;
    }

    MentorProfileDTO view() {
        return new MentorProfileDTO(revision == 0 ? "0" : recordId + "/" + revision, developmentAreas, workPreferences);
    }

    void update(MentorProfileDTO value) {
        developmentAreas = List.copyOf(value.developmentAreas());
        workPreferences = List.copyOf(value.workPreferences());
        revision++;
    }
}
