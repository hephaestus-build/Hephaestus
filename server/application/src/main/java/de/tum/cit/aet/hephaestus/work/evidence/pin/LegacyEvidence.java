package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads the stopped schema before the jobs, attempt files and step links are retired. */
record LegacyEvidence(JdbcTemplate jdbc, long workspace) {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    record Copy(
            UUID id,
            @Nullable UUID job,
            @Nullable UUID review,
            Instant created,
            String state,
            long item,
            @Nullable String revision,
            long requester,
            boolean board,
            JsonNode receipt) {
        boolean calibration() {
            return job == null;
        }
    }

    List<Copy> copies() {
        return jdbc.query(
                """
            SELECT c.id,c.job_id,r.id AS review_id,c.created_at,c.state,r.item_id,r.item_version,
                   r.requested_by_id,r.audience='BOARD',c.payload
            FROM person_evidence_copy c
            LEFT JOIN review_job j ON j.workspace_id=c.workspace_id AND j.id=c.job_id
            LEFT JOIN review r ON r.workspace_id=j.workspace_id AND r.id=j.review_id
            WHERE c.workspace_id=?
            UNION ALL
            SELECT id,NULL,NULL,captured_at,'READY',item_id,item_version,account_id,false,
                   jsonb_build_object('copy',jsonb_build_object('digest',digest,'expiresAt',expires_at),'proof',dependencies)
            FROM calibration_capture WHERE workspace_id=? ORDER BY 1
            """,
                (rs, row) -> new Copy(
                        Objects.requireNonNull(rs.getObject(1, UUID.class)),
                        rs.getObject(2, UUID.class),
                        rs.getObject(3, UUID.class),
                        Objects.requireNonNull(rs.getTimestamp(4)).toInstant(),
                        Objects.requireNonNull(rs.getString(5)),
                        rs.getLong(6),
                        rs.getString(7),
                        rs.getLong(8),
                        rs.getBoolean(9),
                        JSON.readTree(Objects.requireNonNull(rs.getString(10)))),
                workspace,
                workspace);
    }

    record Proof(List<Long> accounts, List<String> sources) {}

    Proof proof(Copy copy) {
        var people = new TreeSet<Long>();
        var sources = new TreeSet<String>();
        if (copy.requester() > 0) people.add(copy.requester());
        if (!copy.calibration()) {
            require(copy.review() != null
                    && "COMPLETE".equals(copy.receipt().path("dependencies").asString("")));
            people.addAll(jdbc.query(
                    """
                SELECT account_id FROM review_person WHERE workspace_id=? AND review_id=?
                UNION SELECT person_account_id FROM result WHERE workspace_id=? AND review_id=?
                    AND evidence_copy_id=? AND person_account_id IS NOT NULL
                """, (rs, n) -> rs.getLong(1), workspace, copy.review(), workspace, copy.review(), copy.id()));
            // The old work feedback reader was stored only in step content. Convert it once to an account key.
            people.addAll(jdbc.query(
                    """
                SELECT reader_id,content->'feedbackReader'->>'person' FROM review_step
                WHERE workspace_id=? AND job_id=? AND evidence_copy_id=? AND reader_key IS NOT NULL AND content IS NOT NULL
                """,
                    (rs, n) -> {
                        String person = rs.getString(2);
                        Long reader = rs.getObject(1, Long.class);
                        require(person != null
                                && (reader == null || reader.toString().equals(person)));
                        return Long.parseLong(Objects.requireNonNull(person));
                    },
                    workspace,
                    copy.job(),
                    copy.id()));
            for (var writer : jdbc.query(
                    """
                SELECT provider_type,provider_origin,subject,team_id FROM review_item_copied_identity
                WHERE workspace_id=? AND review_id=? AND item_id=?
                """,
                    (rs, n) -> new PersonCopyIdentity(
                            Objects.requireNonNull(rs.getString(1)),
                            Objects.requireNonNull(rs.getString(2)),
                            Objects.requireNonNull(rs.getString(3)),
                            rs.getString(4)),
                    workspace,
                    copy.review(),
                    copy.item())) people.add(resolve(writer));
            for (var job : array(copy.receipt(), "copiedJobs")) {
                var origins = jdbc.query(
                        """
                    SELECT r.item_id,r.item_version,r.requested_by_id,r.audience='BOARD'
                    FROM review_job j JOIN review r ON r.workspace_id=j.workspace_id AND r.id=j.review_id
                    WHERE j.workspace_id=? AND j.id=?
                    """,
                        (rs, n) -> new Origin(rs.getLong(1), rs.getString(2), rs.getLong(3), rs.getBoolean(4)),
                        workspace,
                        UUID.fromString(job.asString()));
                require(origins.size() == 1);
                addOrigin(origins.getFirst(), sources, people);
            }
        }
        var proof = copy.calibration() ? copy.receipt().path("proof") : copy.receipt();
        for (String field : List.of("identities", "writers"))
            for (var identity : array(proof, field))
                people.add(resolve(JSON.treeToValue(identity, PersonCopyIdentity.class)));
        if (copy.calibration()) {
            require(copy.requester() > 0);
            var connection = proof.path("connection");
            if (!connection.isMissingNode() && !connection.isNull()) {
                require(connection.isIntegralNumber() && connection.canConvertToLong() && connection.asLong() > 0);
                require(Boolean.TRUE.equals(
                        jdbc.queryForObject("""
                SELECT EXISTS(SELECT 1 FROM item WHERE workspace_id=? AND id=? AND connection_id=?)
                """, Boolean.class, workspace, copy.item(), connection.asLong())));
            }
            for (var role : array(proof, "roles")) {
                var ids = jdbc.query(
                        """
                  SELECT DISTINCT account_id FROM identity WHERE provider_id=? AND provider_user_key=? AND provider_team_id=?
                  """,
                        (rs, n) -> rs.getLong(1),
                        role.path("providerId").asLong(),
                        role.path("subject").asString(),
                        role.path("teamId").asString(""));
                require(ids.size() == 1);
                people.add(ids.getFirst());
            }
        }
        // A saved case can belong to a different person from the one who submitted the board version.
        boolean boardCase = copy.calibration() && (proof.path("connection").isNull() || !proof.has("connection"));
        addOrigin(
                new Origin(
                        copy.item(), copy.revision(), boardCase ? null : copy.requester(), copy.board() || boardCase),
                sources,
                people);
        for (String field :
                copy.calibration() ? List.of("repositories", "sourceRepositories") : List.of("repositories")) {
            for (var repository : array(proof, field)) {
                var keys = jdbc.query(
                        """
                    SELECT c.id,c.kind FROM repository r JOIN identity_provider_view p ON p.id=r.provider_id
                    JOIN repository_to_monitor m ON m.workspace_id=? AND m.native_id=r.native_id
                    JOIN connection c ON c.workspace_id=m.workspace_id AND c.id=m.connection_id AND c.kind=p.type AND c.server_url=p.server_url
                    WHERE r.id=?
                    """,
                        (rs, n) -> SourceDependencies.connection(
                                workspace, rs.getLong(1), Objects.requireNonNull(rs.getString(2))),
                        workspace,
                        repository.asLong());
                require(keys.size() == 1);
                sources.add(keys.getFirst());
            }
        }
        require(!people.isEmpty() && people.first() > 0);
        return new Proof(List.copyOf(people), List.copyOf(sources));
    }

    private static JsonNode array(JsonNode parent, String key) {
        var value = parent.path(key);
        require(value.isArray());
        return value;
    }

    private record Origin(
            long item, @Nullable String revision, @Nullable Long requester, boolean board) {}

    private record Submission(long work, long sender) {}

    private void addOrigin(Origin origin, TreeSet<String> sources, TreeSet<Long> people) {
        require(origin.item() > 0
                && origin.revision() != null
                && !origin.revision().isBlank());
        sources.add(SourceDependencies.item(workspace, origin.item()));
        if (origin.board()) {
            var boards = jdbc.query(
                    """
                SELECT v.work_id,v.account_id FROM item i JOIN captured_version v ON v.workspace_id=i.workspace_id AND v.work_id=i.source_id
                WHERE i.workspace_id=? AND i.id=? AND i.connection_id IS NULL AND i.removed_at IS NULL
                    AND v.id=?
                """,
                    (rs, n) -> new Submission(rs.getLong(1), rs.getLong(2)),
                    workspace,
                    origin.item(),
                    UUID.fromString(Objects.requireNonNull(origin.revision())));
            require(boards.size() == 1);
            var submission = boards.getFirst();
            require(origin.requester() == null || origin.requester() == submission.sender());
            sources.add(SourceDependencies.boardSender(workspace, submission.work(), submission.sender()));
            people.add(submission.sender());
        } else {
            var imports = jdbc.query(
                    """
                SELECT c.id,c.kind FROM item i JOIN connection c ON c.workspace_id=i.workspace_id AND c.id=i.connection_id AND c.kind=i.source_tool
                WHERE i.workspace_id=? AND i.id=? AND i.removed_at IS NULL
                """,
                    (rs, n) -> SourceDependencies.connection(
                            workspace, rs.getLong(1), Objects.requireNonNull(rs.getString(2))),
                    workspace,
                    origin.item());
            require(imports.size() == 1);
            sources.add(imports.getFirst());
        }
    }

    private long resolve(PersonCopyIdentity writer) {
        // A disabled identity can still own historical words. Never use a login or the current membership here.
        var accounts = jdbc
                .query(
                        """
            SELECT i.account_id,p.server_url FROM identity i JOIN identity_provider_view p ON p.id=i.provider_id
            WHERE p.type=? AND i.provider_user_key=? AND i.provider_team_id=?
            """,
                        (rs, n) -> ScmOrigin.same(rs.getString(2), writer.providerOrigin()) ? rs.getLong(1) : 0L,
                        writer.providerType(),
                        writer.subject(),
                        Objects.requireNonNullElse(writer.teamId(), ""))
                .stream()
                .filter(id -> id > 0)
                .distinct()
                .toList();
        require(accounts.size() == 1);
        return accounts.getFirst();
    }

    private record File(String path, String sha256, String permissions, String base64) {}

    private record Step(UUID id, JsonNode content) {}

    private static File file(ResultSet rs, int row) throws SQLException {
        String path = Objects.requireNonNull(rs.getString(1));
        EvidenceQuery.path(path);
        String permissions = Objects.requireNonNull(rs.getString(3));
        PosixFilePermissions.fromString(permissions);
        var bytes = rs.getBytes(4);
        require(bytes != null && bytes.length == rs.getLong(5));
        String hash;
        try {
            hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Objects.requireNonNull(bytes)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
        require(hash.equals(rs.getString(2)));
        return new File(path, hash, permissions, Base64.getEncoder().encodeToString(bytes));
    }

    record Archive(
            String kind,
            UUID id,
            @Nullable UUID job,
            @Nullable UUID review,
            long item,
            String revision,
            List<File> files,
            List<Step> steps) {}

    /** A sealed job can have a trace after its attempt folder is gone. Never invent the missing files. */
    @Nullable
    String archive(Copy copy) {
        String query = copy.calibration()
                ? "SELECT path,sha256,permissions,content FROM calibration_file WHERE workspace_id=? AND account_id=? AND capture_id=?"
                : "SELECT path,sha256,permissions,content FROM review_attempt_input WHERE workspace_id=? AND job_id=? AND copy_id=?";
        var files = new ArrayList<>(jdbc.query(
                """
            SELECT path,sha256,permissions,
                   CASE WHEN sum(octet_length(content)) OVER ()<=? THEN content END,octet_length(content)
            FROM (
            """ + query + ") inputs",
                LegacyEvidence::file,
                EvidenceObjects.MAX_BYTES,
                workspace,
                copy.calibration() ? copy.requester() : copy.job(),
                copy.id()));
        files.sort(Comparator.comparing(File::path));
        if (!files.isEmpty()) {
            var list = new StringBuilder();
            for (var file : files)
                list.append(file.path())
                        .append('\0')
                        .append(file.sha256())
                        .append('\0')
                        .append(file.permissions())
                        .append('\n');
            require(CanonicalDigest.sha256Hex(list.toString())
                    .equals(copy.receipt().at("/copy/digest").asString("")));
        }
        List<Step> steps = copy.calibration()
                ? List.of()
                : jdbc.query(
                        """
                SELECT id,CASE WHEN sum(octet_length(content::text)) OVER ()<=? THEN content::text END
                FROM review_step WHERE workspace_id=? AND job_id=? AND evidence_copy_id=? AND content IS NOT NULL ORDER BY id
                """,
                        (rs, n) -> {
                            var text = rs.getString(2);
                            require(text != null);
                            return new Step(
                                    Objects.requireNonNull(rs.getObject(1, UUID.class)),
                                    JSON.readTree(Objects.requireNonNull(text)));
                        },
                        EvidenceObjects.MAX_BYTES,
                        workspace,
                        copy.job(),
                        copy.id());
        if (files.isEmpty() && steps.isEmpty()) return null;
        return JSON.writeValueAsString(new Archive(
                copy.calibration() ? "calibration" : "review",
                copy.id(),
                copy.job(),
                copy.review(),
                copy.item(),
                Objects.requireNonNull(copy.revision()),
                files,
                steps));
    }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Unverified historical evidence");
    }
}
