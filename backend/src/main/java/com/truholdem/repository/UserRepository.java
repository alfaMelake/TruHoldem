package com.truholdem.repository;

import com.truholdem.model.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface UserRepository extends JpaRepository<User, UUID> {

    Optional<User> findByUsername(String username);

    /** When an administrator last signed the account out everywhere; empty if never. */
    @Query("select u.signedOutAt from User u where u.id = :id")
    Optional<Instant> findSignedOutAtById(@Param("id") UUID id);

    /** @param phoneNumber in the E.164 form accounts are stored with */
    Optional<User> findByPhoneNumber(String phoneNumber);

    Boolean existsByUsername(String username);

    Boolean existsByPhoneNumber(String phoneNumber);

    @Query("SELECT u FROM User u WHERE u.isActive = true")
    List<User> findAllActiveUsers();

    @Query("SELECT u FROM User u WHERE u.lastLogin >= :since")
    List<User> findUsersLoginSince(@Param("since") Instant since);

    @Query("SELECT u FROM User u JOIN u.roles r WHERE r.name = :roleName")
    List<User> findByRoleName(@Param("roleName") String roleName);

    @Query("SELECT COUNT(u) FROM User u WHERE u.createdAt >= :since")
    Long countNewUsersInPeriod(@Param("since") Instant since);

    /** Accounts whose name contains the text, any case: for administrators looking a player up. */
    List<User> findByUsernameContainingIgnoreCase(String text, org.springframework.data.domain.Pageable page);
}
