package io.github.shtaigen.reshima.user;

import java.time.Instant;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface UserRepository extends JpaRepository<User, Long> {

    Optional<User> findByFirebaseUid(String firebaseUid);

    /**
     * Creates the user unless a row for the uid exists. Two concurrent first requests do not fail:
     * the second insert does nothing (ADR-006, FR-01).
     *
     * @return 1 if a row was inserted, 0 if it already existed
     */
    @Modifying
    @Query(value = """
            insert into users (firebase_uid, email, display_name, created_at)
            values (:firebaseUid, :email, :displayName, :createdAt)
            on conflict (firebase_uid) do nothing
            """, nativeQuery = true)
    int insertIfAbsent(@Param("firebaseUid") String firebaseUid,
                       @Param("email") String email,
                       @Param("displayName") String displayName,
                       @Param("createdAt") Instant createdAt);
}
