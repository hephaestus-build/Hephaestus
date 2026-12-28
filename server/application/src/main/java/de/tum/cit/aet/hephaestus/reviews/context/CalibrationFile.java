package de.tum.cit.aet.hephaestus.reviews.context;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonOwned;
import de.tum.cit.aet.hephaestus.reviews.spi.RawObservationAccess;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;
import java.util.UUID;
import lombok.Getter;

@Entity
@PersonOwned
@RawObservationAccess
@Getter
@Table(
        name = "calibration_file",
        uniqueConstraints =
                @UniqueConstraint(
                        name = "uk_calibration_file_path",
                        columnNames = {"account_id", "workspace_id", "capture_id", "path"}))
public class CalibrationFile {
    @Id
    private UUID id;

    @Column(name = "workspace_id", nullable = false)
    private long workspaceId;

    @Column(name = "account_id", nullable = false)
    private long accountId;

    @Column(name = "capture_id", nullable = false)
    private UUID captureId;

    @Column(nullable = false, length = 1024)
    private String path;

    @Column(nullable = false, length = 64)
    private String sha256;

    @Column(nullable = false, length = 9)
    private String permissions;

    @Column(nullable = false)
    private byte[] content;
}
