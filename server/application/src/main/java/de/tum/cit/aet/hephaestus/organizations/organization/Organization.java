package de.tum.cit.aet.hephaestus.organizations.organization;

import de.tum.cit.aet.hephaestus.platform.runtime.ContinuingLifecycle;
import de.tum.cit.aet.hephaestus.platform.runtime.Lifecycle;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import jakarta.persistence.CheckConstraint;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Duration;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.ColumnDefault;
import org.jspecify.annotations.Nullable;

@Entity(name = "CustomerOrganization")
@Table(
        name = "organization",
        check =
                @CheckConstraint(
                        name = "ck_organization",
                        constraint = "host = lower(host) AND (NOT first_organization OR state = 'ACTIVE') "
                                + "AND ((state = 'ERASING') = (erase_after IS NOT NULL))"))
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Organization {
    @ContinuingLifecycle("Erasure can be cancelled until the deadline. Completed erasure removes the organization.")
    public enum State implements Lifecycle<State> {
        ACTIVE,
        SUSPENDED,
        ERASING;

        @Override
        public boolean canTransitionTo(State next) {
            return switch (this) {
                case ACTIVE, ERASING -> next == SUSPENDED;
                case SUSPENDED -> next == ACTIVE || next == ERASING;
            };
        }
    }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private long id;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false, unique = true, length = 253)
    private String host;

    @Column(name = "first_organization", nullable = false, updatable = false)
    @ColumnDefault("false")
    private boolean first;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    @ColumnDefault("'ACTIVE'")
    private State state = State.ACTIVE;

    @Column(name = "erase_after")
    private @Nullable Instant eraseAfter;

    @Version
    @ColumnDefault("0")
    private long version;

    Organization(String name, String host, boolean first) {
        this.first = first;
        rename(name);
        changeHost(host);
    }

    final void rename(String name) {
        if (name.isBlank() || name.length() > 255) throw new IllegalArgumentException("Invalid organization name");
        this.name = name.strip();
    }

    final void changeHost(String host) {
        if (!OrganizationContext.validHost(host)) throw new IllegalArgumentException("Invalid organization host");
        this.host = host;
    }

    void move(String host) {
        // The installation's settings name the first host.
        if (first || state == State.ERASING) throw new IllegalStateException("Cannot move this organization");
        changeHost(host);
    }

    void suspend() {
        if (first || state != State.ACTIVE) throw new IllegalStateException("Cannot suspend this organization");
        state = State.SUSPENDED;
    }

    void resume() {
        if (!state.canTransitionTo(State.ACTIVE)) throw new IllegalStateException("Cannot resume this organization");
        state = State.ACTIVE;
    }

    void requestErasure(Instant now) {
        if (first || !state.canTransitionTo(State.ERASING))
            throw new IllegalStateException("Cannot erase this organization");
        eraseAfter = now.plus(Duration.ofDays(30));
        state = State.ERASING;
    }

    void cancelErasure(Instant now) {
        if (state != State.ERASING || eraseAfter == null || !now.isBefore(eraseAfter)) {
            throw new IllegalStateException("Cannot cancel erasure of this organization");
        }
        eraseAfter = null;
        state = State.SUSPENDED;
    }
}
