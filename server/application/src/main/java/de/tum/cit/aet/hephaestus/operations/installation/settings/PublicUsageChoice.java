package de.tum.cit.aet.hephaestus.operations.installation.settings;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** Whether this installation publishes its statistics. No row: no instance admin chose, so the configuration decides. */
@Entity
@Table(name = "public_usage_policy")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PublicUsageChoice {

    /** Always 1. */
    @Id
    private Long id;

    @Column(name = "public_usage_allowed", nullable = false)
    private boolean publicUsageAllowed;
}
