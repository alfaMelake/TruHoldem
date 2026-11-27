package com.truholdem.service;

import com.truholdem.model.Role;
import com.truholdem.model.User;
import com.truholdem.repository.RoleRepository;
import com.truholdem.repository.UserRepository;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Who the administrators are. The accounts named in {@code app.admin.usernames} (environment
 * variable {@code ADMIN_USERNAMES}, comma-separated) are given the ADMIN role when the server
 * starts, and when an account of that name registers later. The role is what the server
 * checks for every administrative endpoint; nothing on the client grants it.
 */
@Service
public class AdminRoleService {

    private static final Logger log = LoggerFactory.getLogger(AdminRoleService.class);

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final Set<String> usernames;

    public AdminRoleService(UserRepository userRepository, RoleRepository roleRepository,
                          @Value("${app.admin.usernames:}") String usernames) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.usernames = Arrays.stream(usernames.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .map(s -> s.toLowerCase(Locale.ROOT))
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Whether an account of this name is configured to be an administrator. */
    public boolean isConfiguredAdmin(String username) {
        return username != null && usernames.contains(username.toLowerCase(Locale.ROOT));
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional
    public void grantConfiguredAdmins() {
        for (String name : usernames) {
            userRepository.findByUsername(name).ifPresent(this::grantIfConfigured);
        }
    }

    /** Gives a configured account the ADMIN role if it lacks it. */
    @Transactional
    public void grantIfConfigured(User user) {
        if (!isConfiguredAdmin(user.getUsername())) {
            return;
        }
        boolean hasRole = user.getRoles().stream().anyMatch(r -> "ADMIN".equals(r.getName()));
        if (hasRole) {
            return;
        }
        Role admin = roleRepository.findByName("ADMIN").orElseGet(() -> roleRepository.save(new Role("ADMIN",
                "Administrator role")));
        user.addRole(admin);
        userRepository.save(user);
        log.info("Granted the ADMIN role to {} (configured administrator)", user.getUsername());
    }
}
