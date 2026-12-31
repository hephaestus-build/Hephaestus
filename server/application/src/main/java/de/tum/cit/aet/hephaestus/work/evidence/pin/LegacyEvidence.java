package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.connections.contract.HistoricalConnections.Source;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import de.tum.cit.aet.hephaestus.work.evidence.LegacyReviewEvidence;
import de.tum.cit.aet.hephaestus.work.evidence.LegacyReviewEvidence.Copy;
import de.tum.cit.aet.hephaestus.work.evidence.LegacyReviewEvidence.Input;
import de.tum.cit.aet.hephaestus.work.evidence.LegacyReviewEvidence.Origin;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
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
record LegacyEvidence(JdbcTemplate jdbc, long workspace, LegacyReviewEvidence reviews, List<Source> connections) {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    record Proof(List<Long> accounts, List<String> sources) {}

    Proof proof(Copy copy) {
        var people = new TreeSet<Long>();
        var sources = new TreeSet<String>();
        if (copy.requester() > 0) people.add(copy.requester());
        if (!copy.calibration()) {
            require(copy.review() != null
                    && "COMPLETE".equals(copy.receipt().path("dependencies").asString("")));
            var owners = reviews.owners(workspace, copy);
            people.addAll(owners.accounts());
            for (var writer : owners.writers()) people.add(resolve(writer));
            for (var origin : owners.copied()) addOrigin(origin, sources, people);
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
                var keys = connections.stream()
                        .filter(connection -> monitors(connection, repository.asLong()))
                        .map(connection -> SourceDependencies.connection(workspace, connection.id(), connection.tool()))
                        .toList();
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

    /** Whether the connection had the repository of its own provider and origin in the workspace. */
    private boolean monitors(Source connection, long repository) {
        return jdbc.query(
                        """
            SELECT r.native_id,p.type,p.server_url FROM repository r
            JOIN identity_provider_view p ON p.id=r.provider_id WHERE r.id=?
            """,
                        (rs, n) -> connection.tool().equals(rs.getString(2))
                                && ScmOrigin.same(connection.origin(), rs.getString(3))
                                && monitored(connection, rs.getLong(1)),
                        repository)
                .contains(true);
    }

    private boolean monitored(Source connection, long nativeId) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            SELECT EXISTS(SELECT 1 FROM repository_to_monitor WHERE workspace_id=? AND connection_id=? AND native_id=?)
            """, Boolean.class, workspace, connection.id(), nativeId));
    }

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
                WHERE i.workspace_id=? AND i.id=? AND i.source_tool IS NULL AND i.removed_at IS NULL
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
                SELECT s.connection_id,i.source_tool FROM item i
                JOIN item_source s ON s.item_id=i.id AND s.workspace_id=i.workspace_id
                WHERE i.workspace_id=? AND i.id=? AND i.removed_at IS NULL
                """,
                    (rs, n) -> {
                        long id = rs.getLong(1);
                        var tool = rs.getString(2);
                        require(connections.stream()
                                .anyMatch(c -> c.id() == id && c.tool().equals(tool)));
                        return SourceDependencies.connection(workspace, id, Objects.requireNonNull(tool));
                    },
                    workspace,
                    origin.item());
            require(imports.size() == 1);
            sources.add(imports.getFirst());
        }
    }

    private long resolve(PersonCopyIdentity writer) {
        // A disabled identity can still own historical words. Never use a login or the current membership here.
        var providers = jdbc.query(
                "SELECT id,server_url FROM identity_provider_view WHERE type=?",
                (rs, n) -> ScmOrigin.same(rs.getString(2), writer.providerOrigin()) ? rs.getLong(1) : 0L,
                writer.providerType());
        var accounts = providers.stream()
                .filter(id -> id > 0)
                .flatMap(provider -> jdbc
                        .query(
                                """
            SELECT account_id FROM identity WHERE provider_id=? AND provider_user_key=? AND provider_team_id=?
            """,
                                (rs, n) -> rs.getLong(1),
                                provider,
                                writer.subject(),
                                Objects.requireNonNullElse(writer.teamId(), ""))
                        .stream())
                .filter(id -> id > 0)
                .distinct()
                .toList();
        require(accounts.size() == 1);
        return accounts.getFirst();
    }

    private record File(String path, String sha256, String permissions, String base64) {}

    private static File file(Input input) {
        String path = input.path();
        EvidenceQuery.path(path);
        String permissions = input.permissions();
        PosixFilePermissions.fromString(permissions);
        var bytes = new byte[input.content().remaining()];
        input.content().duplicate().get(bytes);
        String hash;
        try {
            hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
        require(hash.equals(input.sha256()));
        return new File(path, hash, permissions, Base64.getEncoder().encodeToString(bytes));
    }

    record Archive(
            String kind,
            UUID id,
            @Nullable UUID job,
            @Nullable UUID review,
            long item,
            String revision,
            List<File> files) {}

    /** A sealed job can have a trace after its attempt folder is gone. Never invent the missing files. */
    @Nullable
    String archive(Copy copy) {
        var files = reviews.files(workspace, copy, EvidenceObjects.MAX_BYTES).stream()
                .map(LegacyEvidence::file)
                .sorted(Comparator.comparing(File::path))
                .toList();
        if (files.isEmpty()) return null;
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
        return JSON.writeValueAsString(new Archive(
                copy.calibration() ? "calibration" : "review",
                copy.id(),
                copy.job(),
                copy.review(),
                copy.item(),
                Objects.requireNonNull(copy.revision()),
                files));
    }

    private static void require(boolean valid) {
        if (!valid) throw new IllegalArgumentException("Unverified historical evidence");
    }
}
