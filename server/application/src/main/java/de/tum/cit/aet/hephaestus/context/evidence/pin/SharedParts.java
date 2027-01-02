package de.tum.cit.aet.hephaestus.context.evidence.pin;

import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** The digest selects a reservation. Only a reference to its random address can reopen it. */
record SharedParts(ArtifactIndex index, EvidenceObjects objects, Clock clock, String authority) {
    SharedParts(ArtifactIndex index, EvidenceObjects objects, Clock clock) {
        this(index, objects, clock, "part");
    }

    private static final int INLINE_BYTES = 1024;

    ArtifactIndex.Stored keep(
            long workspace,
            String identity,
            String text,
            boolean allowInline,
            List<String> dependencies,
            List<Long> accounts,
            BooleanSupplier permitted) {
        return keep(workspace, identity, text, allowInline, false, dependencies, accounts, permitted);
    }

    /** An excerpt leaves out parts of the same projection. It never answers a later request for the whole. */
    ArtifactIndex.Stored keep(
            long workspace,
            String identity,
            String text,
            boolean allowInline,
            boolean excerpt,
            List<String> dependencies,
            List<Long> accounts,
            BooleanSupplier permitted) {
        var bytes = text.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > ObjectKey.CAPACITY || bytes.length == 0) throw EvidenceQuery.invalid();
        var digest = CanonicalDigest.sha256Hex(text);
        var key = new CanonicalDigest().add(authority).add(identity).add(digest);
        dependencies.forEach(key::add);
        accounts.forEach(id -> key.add(id.toString()));
        String request = key.hex();
        var existing = index.find(workspace, request);
        var id = UUID.randomUUID();
        var pin = EvidenceService.JSON.createObjectNode().put("identity", identity);
        if (excerpt) pin.put("excerpt", true);
        var metadata = new ArtifactIndex.Metadata(digest, authority, pin, bytes.length, accounts, dependencies, null);
        // A receipt is a database record. It contains the version and the shape of the answer, never the body.
        if (allowInline && existing.isEmpty() && (bytes.length <= INLINE_BYTES || authority.equals("receipt")))
            pin.put(
                    "ciphertext",
                    Base64.getEncoder().encodeToString(metadata.key().encrypt(workspace, id, bytes)));
        if (!permitted.getAsBoolean()) throw new SecurityException();
        boolean reserved = existing.isEmpty() && index.begin(workspace, request, id, null, metadata);
        // An inline reservation includes the authenticated bytes and becomes ready in the same statement.
        if (!reserved || pin.has("ciphertext")) {
            var row = existing.or(() -> index.find(workspace, request)).orElseThrow(SecurityException::new);
            var prior = require(row, identity);
            if (!prior.requestDigest().equals(digest)
                    || !prior.dependencies().equals(dependencies)
                    || !prior.accounts().equals(accounts)) throw new SecurityException();
            if (row.state().equals("ready")) return row;
            if (!row.state().equals("pending")) throw new SecurityException();
            id = row.id();
            metadata = prior;
        }
        outsideTransaction();
        var recovered = reserved ? Optional.<String>empty() : objects.recover(workspace, id);
        String version;
        if (recovered.isPresent()) {
            version = recovered.get();
            if (!Arrays.equals(metadata.key().get(objects, workspace, id, version, bytes.length), bytes))
                throw new IllegalStateException("Conflicting part");
        } else {
            version = metadata.key().put(objects, workspace, id, bytes);
        }
        if (!permitted.getAsBoolean()) throw new SecurityException();
        index.publish(workspace, id, version);
        var published = index.find(workspace, request).orElseThrow(SecurityException::new);
        if (!id.equals(published.id())
                || !version.equals(published.version())
                || !published.state().equals("ready")) throw new SecurityException();
        return published;
    }

    String open(long workspace, String identity, UUID id) {
        var request = index.requestFor(workspace, id).orElseThrow(SecurityException::new);
        var row = index.find(workspace, request).orElseThrow(SecurityException::new);
        if (!row.retained() || !id.equals(row.id())) throw new SecurityException();
        var text = decrypt(workspace, identity, row);
        if (!index.hold(workspace, id)) throw new SecurityException();
        return text;
    }

    /** Only initial capture and erasure can work from a row without an existing reference. */
    String decrypt(long workspace, String identity, ArtifactIndex.Stored row) {
        var id = row.id();
        var metadata = require(row, identity);
        if (!row.state().equals("ready")) throw new SecurityException();
        if (metadata.pin().has("ciphertext")) return inline(workspace, id, metadata);
        outsideTransaction();
        return checked(
                metadata,
                metadata.key().get(objects, workspace, id, Objects.requireNonNull(row.version()), metadata.bytes()));
    }

    /** This path cannot read the bucket, even if a damaged row has lost its inline ciphertext. */
    static String inlineReceipt(long workspace, ArtifactIndex.Stored row, Clock clock) {
        var metadata = row.metadata();
        if (metadata == null
                || !metadata.authority().equals("receipt")
                || row.expiredForRead(clock.instant())
                || !row.state().equals("ready")) throw new SecurityException();
        if (!metadata.pin().hasNonNull("ciphertext")) throw new EvidenceUnavailable();
        return inline(workspace, row.id(), metadata);
    }

    private static String inline(long workspace, UUID id, ArtifactIndex.Metadata metadata) {
        var bytes =
                Base64.getDecoder().decode(metadata.pin().required("ciphertext").asString());
        return checked(metadata, metadata.key().decrypt(workspace, id, bytes, metadata.bytes()));
    }

    private static String checked(ArtifactIndex.Metadata metadata, byte[] bytes) {
        var text = new String(bytes, StandardCharsets.UTF_8);
        if (!metadata.requestDigest().equals(CanonicalDigest.sha256Hex(text))) throw new SecurityException();
        return text;
    }

    private ArtifactIndex.Metadata require(ArtifactIndex.Stored row, String identity) {
        var metadata = row.metadata();
        if (metadata == null
                || !authority.equals(metadata.authority())
                || row.expired(clock.instant())
                || !identity.equals(metadata.pin().path("identity").asString(""))) throw new SecurityException();
        return metadata;
    }

    private static void outsideTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("An evidence request cannot hold a transaction");
    }
}
