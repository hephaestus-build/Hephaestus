package de.tum.cit.aet.hephaestus.context.evidence.pin;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.springframework.context.annotation.Primary;

@Primary
public class InMemoryEvidenceObjects implements EvidenceObjects {
    private record Address(long workspaceId, UUID id) {}

    private final Map<Address, byte[]> objects = new ConcurrentHashMap<>();

    @Override
    public String put(long workspaceId, UUID id, byte[] bytes) {
        objects.put(new Address(workspaceId, id), bytes.clone());
        return id.toString();
    }

    @Override
    public Optional<String> recover(long workspaceId, UUID id) {
        return objects.containsKey(new Address(workspaceId, id)) ? Optional.of(id.toString()) : Optional.empty();
    }

    @Override
    public byte[] get(long workspaceId, UUID id, String version, int bytes) {
        var value = Objects.requireNonNull(objects.get(new Address(workspaceId, id)));
        if (!id.toString().equals(version) || value.length != bytes) throw new IllegalArgumentException();
        return value.clone();
    }

    @Override
    public Set<Long> captureWorkspaces() {
        return objects.keySet().stream().map(Address::workspaceId).collect(Collectors.toSet());
    }

    @Override
    public void erase(long workspaceId, UUID id) {
        objects.remove(new Address(workspaceId, id));
    }
}
