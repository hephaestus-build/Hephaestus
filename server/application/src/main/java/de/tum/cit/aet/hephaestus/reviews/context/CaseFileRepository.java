package de.tum.cit.aet.hephaestus.reviews.context;

import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.Repository;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The stored files of saved cases, read by capture and owner only. */
@Transactional(readOnly = true)
interface CaseFileRepository extends Repository<CalibrationFile, UUID> {
    /** One stored file with its content. */
    interface StoredFile {
        String getPath();

        String getSha256();

        String getPermissions();

        byte[] getContent();
    }

    @NativeQuery("""
            SELECT path AS "path",sha256 AS "sha256",permissions AS "permissions",content AS "content"
            FROM calibration_file
            WHERE workspace_id=:workspaceId AND account_id=:accountId AND capture_id=:captureId ORDER BY path
            """)
    List<StoredFile> findFiles(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("captureId") UUID captureId);

    @Transactional(propagation = Propagation.MANDATORY)
    @Modifying
    @NativeQuery("""
            INSERT INTO calibration_file(id,workspace_id,account_id,capture_id,path,sha256,permissions,content)
            VALUES(gen_random_uuid(),:workspaceId,:accountId,:captureId,:#{#file.path()},:#{#file.sha256()},:#{#file.permissions()},:content)
            """)
    int insert(
            @Param("workspaceId") long workspaceId,
            @Param("accountId") long accountId,
            @Param("captureId") UUID captureId,
            @Param("file") AttemptInputs.RecordedFile file,
            @Param("content") byte[] content);
}
