package io.github.shtaigen.reshima.group;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import org.jspecify.annotations.Nullable;

/**
 * Row of {@code invites} (V1, ADR-003, ADR-007). Inserted only by the native insert in
 * {@link InviteRepository#insertIfCodeFree} (collision handling); loaded only to revoke.
 */
@Entity
@Table(name = "invites")
class Invite {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "group_id", nullable = false, updatable = false)
    private Long groupId;

    @Column(name = "code", nullable = false, updatable = false, length = 16)
    private String code;

    /** Null after the creator is deleted ({@code on delete set null}). */
    @Column(name = "created_by", updatable = false)
    private @Nullable Long createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    @Column(name = "revoked_at")
    private @Nullable Instant revokedAt;

    protected Invite() {
    }

    /** Sets {@code revoked_at} once; an invite already revoked keeps its first time (ADR-007). */
    void revoke(Instant now) {
        if (revokedAt == null) {
            revokedAt = now;
        }
    }
}
