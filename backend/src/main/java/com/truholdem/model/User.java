package com.truholdem.model;

import jakarta.persistence.*;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;

@Entity
@Table(name = "users")
public class User implements UserDetails {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;

    @Column(name = "username", unique = true, nullable = false, length = 50)
    @NotBlank
    @Size(min = 3, max = 50)
    private String username;

    /** What the account signs in with, in E.164 form (see PhoneNumber). Never shown to other players. */
    @Column(name = "phone_number", unique = true, nullable = false, length = 16)
    @NotBlank
    @Size(max = 16)
    private String phoneNumber;

    @Column(name = "password_hash", nullable = false)
    private String passwordHash;

    @Column(name = "first_name", length = 50)
    @Size(max = 50)
    private String firstName;

    @Column(name = "last_name", length = 50)
    @Size(max = 50)
    private String lastName;

    @Column(name = "avatar_url")
    private String avatarUrl;

    @Column(name = "is_active", nullable = false)
    private boolean isActive = true;

    @Column(name = "last_login")
    private Instant lastLogin;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * Until when this account may not take a seat at a cash table, set by an administrator with
     * a reason; null for no restriction. Never interrupts a hand: a player already seated keeps
     * playing and leaves with their stack, and is only refused the next seat or buy-in.
     */
    @Column(name = "cash_blocked_until")
    private Instant cashBlockedUntil;

    @Column(name = "cash_block_reason", length = 500)
    private String cashBlockReason;

    @Column(name = "cash_blocked_by", length = 100)
    private String cashBlockedBy;

    public Instant getCashBlockedUntil() { return cashBlockedUntil; }
    public String getCashBlockReason() { return cashBlockReason; }
    public String getCashBlockedBy() { return cashBlockedBy; }

    /** Restricts, or with a null time lifts the restriction on, taking cash-table seats. */
    public void blockCashGames(Instant until, String reason, String by) {
        this.cashBlockedUntil = until;
        this.cashBlockReason = until == null ? null : reason;
        this.cashBlockedBy = until == null ? null : by;
    }

    /** Whether the account may not take a cash-table seat at this moment. */
    public boolean isCashBlockedAt(Instant now) {
        return cashBlockedUntil != null && now.isBefore(cashBlockedUntil);
    }

    /**
     * When an administrator last signed this account out everywhere: every sign-in made before
     * then is refused -- its tokens, and any table connection opened with one. Null if never.
     */
    @Column(name = "signed_out_at")
    private Instant signedOutAt;

    public Instant getSignedOutAt() { return signedOutAt; }

    public void signOutEverywhere(Instant at) {
        this.signedOutAt = at;
    }

    /**
     * Whether a sign-in made at this moment still stands. Tokens carry their issue time to the
     * second, so the sign-out is compared to the second too: a sign-in in the same second as the
     * sign-out is refused, never one from before it let through.
     */
    public boolean isSignInValid(Instant signedInAt) {
        return signInStands(signedInAt, signedOutAt);
    }

    /** {@link #isSignInValid}, for a sign-out time read on its own. */
    public static boolean signInStands(Instant signedInAt, Instant signedOutAt) {
        if (signedOutAt == null) {
            return true;
        }
        return signedInAt != null && signedInAt.isAfter(signedOutAt.truncatedTo(java.time.temporal.ChronoUnit.SECONDS));
    }

    @ManyToMany(fetch = FetchType.EAGER)
    @JoinTable(
        name = "user_roles",
        joinColumns = @JoinColumn(name = "user_id"),
        inverseJoinColumns = @JoinColumn(name = "role_id")
    )
    private Set<Role> roles = new HashSet<>();

    @OneToMany(mappedBy = "user", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<RefreshToken> refreshTokens = new ArrayList<>();

    public User() {}

    public User(String username, String phoneNumber, String passwordHash) {
        this.username = username;
        this.phoneNumber = phoneNumber;
        this.passwordHash = passwordHash;
        this.createdAt = Instant.now();
        this.updatedAt = Instant.now();
    }

    @PrePersist
    protected void onCreate() {
        createdAt = Instant.now();
        updatedAt = Instant.now();
    }

    @PreUpdate
    protected void onUpdate() {
        updatedAt = Instant.now();
    }

    // UserDetails implementation
    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return roles.stream()
                .map(role -> new SimpleGrantedAuthority("ROLE_" + role.getName()))
                .collect(Collectors.toList());
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public boolean isAccountNonExpired() {
        return isActive;
    }

    @Override
    public boolean isAccountNonLocked() {
        return isActive;
    }

    @Override
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    public boolean isEnabled() {
        return isActive;
    }

    // Getters and setters
    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    @Override
    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getPhoneNumber() {
        return phoneNumber;
    }

    public void setPhoneNumber(String phoneNumber) {
        this.phoneNumber = phoneNumber;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public String getFirstName() {
        return firstName;
    }

    public void setFirstName(String firstName) {
        this.firstName = firstName;
    }

    public String getLastName() {
        return lastName;
    }

    public void setLastName(String lastName) {
        this.lastName = lastName;
    }

    public String getFullName() {
        return (firstName != null ? firstName : "") + 
               (lastName != null ? " " + lastName : "").trim();
    }

    public String getAvatarUrl() {
        return avatarUrl;
    }

    public void setAvatarUrl(String avatarUrl) {
        this.avatarUrl = avatarUrl;
    }

    public boolean isActive() {
        return isActive;
    }

    public void setActive(boolean active) {
        isActive = active;
    }

    public Instant getLastLogin() {
        return lastLogin;
    }

    public void setLastLogin(Instant lastLogin) {
        this.lastLogin = lastLogin;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public Set<Role> getRoles() {
        return roles;
    }

    public void setRoles(Set<Role> roles) {
        this.roles = roles;
    }

    public void addRole(Role role) {
        roles.add(role);
    }

    public void removeRole(Role role) {
        roles.remove(role);
    }

    public List<RefreshToken> getRefreshTokens() {
        return refreshTokens;
    }

    public void setRefreshTokens(List<RefreshToken> refreshTokens) {
        this.refreshTokens = refreshTokens;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        User user = (User) o;
        return Objects.equals(id, user.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "User{" +
                "id=" + id +
                ", username='" + username + '\'' +
                ", isActive=" + isActive +
                ", createdAt=" + createdAt +
                '}';
    }
}
