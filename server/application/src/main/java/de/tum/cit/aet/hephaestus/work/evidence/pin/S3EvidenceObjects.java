package de.tum.cit.aet.hephaestus.work.evidence.pin;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.ListObjectVersionsRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.evidence.bucket")
final class S3EvidenceObjects implements EvidenceObjects, AutoCloseable {
    private final S3Client client;
    private final String bucket;

    @Autowired
    S3EvidenceObjects(
            @Value("${HEPHAESTUS_EVIDENCE_BUCKET}") String bucket,
            @Value("${HEPHAESTUS_EVIDENCE_ENDPOINT}") URI endpoint,
            @Value("${HEPHAESTUS_EVIDENCE_REGION}") String region,
            @Value("${HEPHAESTUS_EVIDENCE_ACCESS_KEY}") String access,
            @Value("${HEPHAESTUS_EVIDENCE_SECRET_KEY}") String secret) {
        this(client(endpoint, region, access, secret), bucket);
    }

    static S3Client client(URI endpoint, String region, String access, String secret) {
        return S3Client.builder()
                .endpointOverride(endpoint)
                .region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(AwsBasicCredentials.create(access, secret)))
                .serviceConfiguration(
                        config -> config.pathStyleAccessEnabled(true).chunkedEncodingEnabled(false))
                .httpClientBuilder(UrlConnectionHttpClient.builder()
                        .connectionTimeout(Duration.ofSeconds(3))
                        .socketTimeout(Duration.ofSeconds(10)))
                .overrideConfiguration(config -> config.apiCallTimeout(Duration.ofSeconds(15)))
                .build();
    }

    S3EvidenceObjects(S3Client client, String bucket) {
        this.client = client;
        this.bucket = bucket;
    }

    private static String key(long workspace, UUID id) {
        return "captures/" + workspace + "/" + id;
    }

    @Override
    public String put(long workspace, UUID id, byte[] bytes) {
        var request = PutObjectRequest.builder()
                .bucket(bucket)
                .key(key(workspace, id))
                .ifNoneMatch("*")
                .build();
        var version = client.putObject(request, RequestBody.fromBytes(bytes)).versionId();
        if (version == null || version.isBlank() || version.equals("null"))
            throw new IllegalStateException("Evidence bucket requires versioning");
        return version;
    }

    @Override
    public Optional<String> recover(long workspace, UUID id) {
        String key = key(workspace, id);
        var request =
                ListObjectVersionsRequest.builder().bucket(bucket).prefix(key).build();
        String version = null;
        for (var page : client.listObjectVersionsPaginator(request)) {
            for (var object : page.versions()) {
                if (!key.equals(object.key())) continue;
                if (version != null
                        || object.versionId() == null
                        || object.versionId().isBlank()
                        || "null".equals(object.versionId()))
                    throw new IllegalStateException("Ambiguous historical object version");
                version = object.versionId();
            }
            if (page.deleteMarkers().stream().anyMatch(marker -> key.equals(marker.key())))
                throw new IllegalStateException("Historical object was deleted");
        }
        return Optional.ofNullable(version);
    }

    @Override
    public byte[] get(long workspace, UUID id, String version, int bytes) {
        if (bytes <= 0 || bytes > MAX_BYTES) throw EvidenceQuery.invalid();
        var request = GetObjectRequest.builder()
                .bucket(bucket)
                .key(key(workspace, id))
                .versionId(version)
                .build();
        try (var stream = client.getObject(request)) {
            if (!version.equals(stream.response().versionId())
                    || stream.response().contentLength() != bytes) {
                stream.abort();
                throw new IllegalStateException("Evidence version mismatch");
            }
            return stream.readNBytes(bytes + 1);
        } catch (IOException | SdkException failure) {
            throw new IllegalStateException("Evidence object unavailable", failure);
        }
    }

    /** A personal workspace row can disappear before its last object is removed. Only enumerate workspace prefixes. */
    @Override
    public Set<Long> captureWorkspaces() {
        var ids = new HashSet<Long>();
        var request = ListObjectVersionsRequest.builder()
                .bucket(bucket)
                .prefix("captures/")
                .delimiter("/")
                .build();
        for (var page : client.listObjectVersionsPaginator(request)) {
            for (var prefix : page.commonPrefixes()) {
                var value = prefix.prefix();
                if (!value.matches("captures/[1-9][0-9]{0,18}/")) continue;
                try {
                    ids.add(Long.parseLong(value.substring("captures/".length(), value.length() - 1)));
                } catch (NumberFormatException ignored) {
                    // A prefix outside the range of workspace ids cannot name one of our captures.
                }
            }
        }
        return ids;
    }

    @Override
    public void erase(long workspace, UUID id) {
        String key = key(workspace, id);
        // A lost PUT reply leaves no version id in SQL. A delete marker alone would retain the bytes.
        var request =
                ListObjectVersionsRequest.builder().bucket(bucket).prefix(key).build();
        for (var page : client.listObjectVersionsPaginator(request)) {
            for (var object : page.versions()) {
                if (key.equals(object.key()))
                    client.deleteObject(DeleteObjectRequest.builder()
                            .bucket(bucket)
                            .key(key)
                            .versionId(object.versionId())
                            .build());
            }
        }
    }

    @Override
    @PreDestroy
    public void close() {
        client.close();
    }
}
