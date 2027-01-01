package de.tum.cit.aet.hephaestus.context.connections.connection;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

/** One public address and one hold for the instance, with their own revision. */
@Entity
@Table(name = "connection_public_address")
@Getter
@Setter
@NoArgsConstructor
public class PublicAddress {

    static final long SINGLETON_ID = 1L;

    @Id
    private Long id;

    /**
     * The public origin that this database belongs to. Hephaestus changes nothing at a provider while its configured
     * address has another origin, because webhooks and tokens can belong to the server at this address. Null: no server
     * stored its address yet.
     */
    @Column(name = "public_address", length = 512)
    private @Nullable String publicAddress;

    /** When an instance admin confirmed {@link #publicAddress}. Null: a server start or a webhook check stored it. */
    @Column(name = "public_address_confirmed_at")
    private @Nullable Instant publicAddressConfirmedAt;

    /** Whether provider changes wait for an instance admin, whatever address is stored. */
    @Column(name = "provider_changes_held", nullable = false)
    @ColumnDefault("false")
    private boolean providerChangesHeld;

    @Version
    @Column(name = "version", nullable = false)
    @ColumnDefault("0")
    private long version;

    static PublicAddress undecided() {
        var address = new PublicAddress();
        address.setId(SINGLETON_ID);
        return address;
    }
}
