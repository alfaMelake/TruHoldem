package com.truholdem.service;

import com.truholdem.dto.UserProfileDto;
import com.truholdem.dto.UserRegistrationDto;
import com.truholdem.dto.UserUpdateDto;
import com.truholdem.exception.ResourceNotFoundException;
import com.truholdem.exception.UserAlreadyExistsException;
import com.truholdem.mapper.UserMapper;
import com.truholdem.model.PhoneNumber;
import com.truholdem.model.Role;
import com.truholdem.model.User;
import com.truholdem.repository.RoleRepository;
import com.truholdem.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@Transactional
public class UserService implements UserDetailsService {

    private static final Logger logger = LoggerFactory.getLogger(UserService.class);

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;

    /** Names the accounts to make administrators; optional so tests can build the service without it. */
    private AdminRoleService adminRoles;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    public void setAdminRoles(AdminRoleService adminRoles) {
        this.adminRoles = adminRoles;
    }
    private final PasswordEncoder passwordEncoder;
    private final UserMapper userMapper;

    public UserService(UserRepository userRepository, 
                      RoleRepository roleRepository,
                      PasswordEncoder passwordEncoder,
                      UserMapper userMapper) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.passwordEncoder = passwordEncoder;
        this.userMapper = userMapper;
    }

    @Override
    @Transactional(readOnly = true)
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        logger.debug("Loading user by username: {}", username);
        return userRepository.findByUsername(username)
                .orElseThrow(() -> new UsernameNotFoundException("User not found: " + username));
    }

    @Transactional
    public User createUser(UserRegistrationDto registrationDto) {
        logger.info("Creating new user with username: {}", registrationDto.getUsername());

        String phoneNumber = PhoneNumber.parse(registrationDto.getPhoneNumber())
                .map(PhoneNumber::e164)
                .orElseThrow(() -> new IllegalArgumentException("Please provide a valid phone number"));
        validateUserRegistration(registrationDto.getUsername(), phoneNumber);

        User user = new User();
        user.setUsername(registrationDto.getUsername());
        user.setPhoneNumber(phoneNumber);
        user.setPasswordHash(passwordEncoder.encode(registrationDto.getPassword()));

        // Assign default USER role
        Role userRole = roleRepository.findByName("USER")
                .orElseThrow(() -> new IllegalStateException("Default USER role not found"));
        user.addRole(userRole);

        if (adminRoles != null && adminRoles.isConfiguredAdmin(user.getUsername())) {
            roleRepository.findByName("ADMIN").ifPresent(user::addRole);
        }

        try {
            User savedUser = userRepository.saveAndFlush(user);
            logger.info("User created successfully with ID: {}", savedUser.getId());
            return savedUser;
        } catch (DataIntegrityViolationException e) {
            // Somebody took the name or the number between the check above and now.
            throw new UserAlreadyExistsException("That phone number or username is already taken");
        }
    }

    @Transactional(readOnly = true)
    @Cacheable(value = "users", key = "#id")
    public Optional<User> findById(UUID id) {
        return userRepository.findById(id);
    }

    @Transactional(readOnly = true)
    public Optional<User> findByUsername(String username) {
        return userRepository.findByUsername(username);
    }

    /** The account a number signs in to, however the number was typed. */
    @Transactional(readOnly = true)
    public Optional<User> findByPhoneNumber(String typed) {
        return PhoneNumber.parse(typed)
                .flatMap(number -> userRepository.findByPhoneNumber(number.e164()));
    }

    @Transactional
    @CacheEvict(value = "users", key = "#user.id")
    public User updateUser(User user, UserUpdateDto updateDto) {
        logger.info("Updating user with ID: {}", user.getId());

        if (updateDto.getFirstName() != null) {
            user.setFirstName(updateDto.getFirstName());
        }
        if (updateDto.getLastName() != null) {
            user.setLastName(updateDto.getLastName());
        }
        if (updateDto.getAvatarUrl() != null) {
            user.setAvatarUrl(updateDto.getAvatarUrl());
        }

        return userRepository.save(user);
    }

    @Transactional
    @CacheEvict(value = "users", key = "#userId")
    public void deactivateUser(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with ID: " + userId));
        
        user.setActive(false);
        userRepository.save(user);
        logger.info("User deactivated: {}", userId);
    }

    @Transactional
    @CacheEvict(value = "users", key = "#userId")
    public void activateUser(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with ID: " + userId));
        
        user.setActive(true);
        userRepository.save(user);
        logger.info("User activated: {}", userId);
    }

    @Transactional
    public void updateLastLogin(User user) {
        user.setLastLogin(Instant.now());
        userRepository.save(user);
    }

    @Transactional(readOnly = true)
    public List<User> findAllActiveUsers() {
        return userRepository.findAllActiveUsers();
    }

    @Transactional(readOnly = true)
    public List<User> findRecentlyActiveUsers(Instant since) {
        return userRepository.findUsersLoginSince(since);
    }

    @Transactional(readOnly = true)
    public Long countNewUsersInPeriod(Instant since) {
        return userRepository.countNewUsersInPeriod(since);
    }

    @Transactional
    public User addRoleToUser(UUID userId, String roleName) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with ID: " + userId));
        
        Role role = roleRepository.findByName(roleName)
                .orElseThrow(() -> new ResourceNotFoundException("Role not found: " + roleName));
        
        user.addRole(role);
        return userRepository.save(user);
    }

    @Transactional
    public User removeRoleFromUser(UUID userId, String roleName) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with ID: " + userId));
        
        Role role = roleRepository.findByName(roleName)
                .orElseThrow(() -> new ResourceNotFoundException("Role not found: " + roleName));
        
        user.removeRole(role);
        return userRepository.save(user);
    }

    @Transactional(readOnly = true)
    public UserProfileDto getUserProfile(UUID userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new ResourceNotFoundException("User not found with ID: " + userId));
        
        return userMapper.toProfileDto(user);
    }

    @Transactional
    public void changePassword(User user, String newPassword) {
        user.setPasswordHash(passwordEncoder.encode(newPassword));
        userRepository.save(user);
        logger.info("Password changed for user: {}", user.getUsername());
    }

    private void validateUserRegistration(String username, String phoneNumber) {
        if (userRepository.existsByUsername(username)) {
            throw new UserAlreadyExistsException("Username already exists: " + username);
        }

        if (userRepository.existsByPhoneNumber(phoneNumber)) {
            throw new UserAlreadyExistsException("This phone number is already registered");
        }
    }
}
