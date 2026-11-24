package com.truholdem.controller;

import com.truholdem.config.api.ApiV1Config;
import com.truholdem.dto.*;
import com.truholdem.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.web.bind.annotation.*;


@RestController
@RequestMapping("/auth")
@Tag(name = "Authentication", description = "User authentication, JWT token management, and session control")
public class AuthController {

    private static final Logger logger = LoggerFactory.getLogger(AuthController.class);

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/login")
    @Operation(
        summary = "User login",
        description = """
            Authenticate with a phone number and password and receive JWT tokens.
            
            **Returns:**
            - `accessToken`: Short-lived JWT for API authentication
            - `refreshToken`: Long-lived token for obtaining new access tokens
            - `tokenType`: Always "Bearer"
            """
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Login successful",
            content = @Content(schema = @Schema(implementation = JwtResponseDto.class))
        ),
        @ApiResponse(
            responseCode = "401",
            description = "Invalid credentials",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class))
        )
    })
    public ResponseEntity<JwtResponseDto> login(@Valid @RequestBody LoginRequestDto loginRequest) {
        logger.info("Login attempt");
        JwtResponseDto response = authService.login(loginRequest);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/register")
    @Operation(
        summary = "User registration",
        description = """
            Register a new user account.
            
            **Requirements:**
            - Phone number: unique; an Ethiopian mobile (09..., 07... or +251...), or any
              other number written with its country code
            - Username: 3-50 characters, unique; the name shown at the table
            - Password: Minimum 8 characters
            """
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Registration successful",
            content = @Content(schema = @Schema(implementation = MessageResponseDto.class))
        ),
        @ApiResponse(
            responseCode = "409",
            description = "User already exists",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class))
        ),
        @ApiResponse(
            responseCode = "400",
            description = "Invalid input data",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class))
        )
    })
    public ResponseEntity<MessageResponseDto> register(@Valid @RequestBody UserRegistrationDto registrationRequest) {
        logger.info("Registration attempt for username: {}", registrationRequest.getUsername());
        MessageResponseDto response = authService.register(registrationRequest);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/refresh")
    @Operation(
        summary = "Refresh JWT token",
        description = "Exchange a valid refresh token for a new access token pair"
    )
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Token refreshed successfully",
            content = @Content(schema = @Schema(implementation = JwtResponseDto.class))
        ),
        @ApiResponse(
            responseCode = "403",
            description = "Invalid or expired refresh token",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class))
        )
    })
    public ResponseEntity<JwtResponseDto> refreshToken(@Valid @RequestBody TokenRefreshRequestDto request) {
        logger.debug("Token refresh request received");
        JwtResponseDto response = authService.refreshToken(request);
        return ResponseEntity.ok(response);
    }

    @PostMapping("/logout")
    @Operation(
        summary = "User logout",
        description = "Ends this device's session, named by its refresh token. Without one, every session of the account is ended"
    )
    @SecurityRequirement(name = "bearerAuth")
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Logout successful",
            content = @Content(schema = @Schema(implementation = MessageResponseDto.class))
        ),
        @ApiResponse(
            responseCode = "401",
            description = "User not authenticated",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class))
        )
    })
    public ResponseEntity<MessageResponseDto> logout(
            @AuthenticationPrincipal UserDetails userDetails,
            @RequestBody(required = false) TokenRefreshRequestDto session) {
        if (userDetails == null) {
            return ResponseEntity.status(401).body(new MessageResponseDto("User not authenticated"));
        }
        logger.info("Logout request for user: {}", userDetails.getUsername());
        MessageResponseDto response = session == null || session.getRefreshToken() == null
                ? authService.logout(userDetails.getUsername())
                : authService.logout(userDetails.getUsername(), session.getRefreshToken());
        return ResponseEntity.ok(response);
    }

    @PostMapping("/logout-all")
    @Operation(
        summary = "Logout from all devices",
        description = "Invalidate all refresh tokens for the user, logging out from all devices"
    )
    @SecurityRequirement(name = "bearerAuth")
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Logout from all devices successful",
            content = @Content(schema = @Schema(implementation = MessageResponseDto.class))
        ),
        @ApiResponse(
            responseCode = "401",
            description = "User not authenticated",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class))
        )
    })
    public ResponseEntity<MessageResponseDto> logoutAllDevices(@AuthenticationPrincipal UserDetails userDetails) {
        if (userDetails == null) {
            return ResponseEntity.status(401).body(new MessageResponseDto("User not authenticated"));
        }
        logger.info("Logout all devices request for user: {}", userDetails.getUsername());
        MessageResponseDto response = authService.logoutAllDevices(userDetails.getUsername());
        return ResponseEntity.ok(response);
    }

    @PostMapping("/change-password")
    @Operation(
        summary = "Change password",
        description = "Change the current user's password. Requires current password for verification."
    )
    @SecurityRequirement(name = "bearerAuth")
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Password changed successfully",
            content = @Content(schema = @Schema(implementation = MessageResponseDto.class))
        ),
        @ApiResponse(
            responseCode = "401",
            description = "Invalid current password",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class))
        ),
        @ApiResponse(
            responseCode = "400",
            description = "Invalid input data",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class))
        )
    })
    public ResponseEntity<MessageResponseDto> changePassword(
            @AuthenticationPrincipal UserDetails userDetails,
            @Valid @RequestBody ChangePasswordRequestDto request) {
        if (userDetails == null) {
            return ResponseEntity.status(401).body(new MessageResponseDto("User not authenticated"));
        }
        logger.info("Password change request for user: {}", userDetails.getUsername());
        MessageResponseDto response = authService.changePassword(userDetails.getUsername(), request);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/validate")
    @Operation(
        summary = "Validate JWT token",
        description = "Check if the current JWT token is valid and not expired"
    )
    @SecurityRequirement(name = "bearerAuth")
    @ApiResponses({
        @ApiResponse(
            responseCode = "200",
            description = "Token is valid",
            content = @Content(schema = @Schema(implementation = MessageResponseDto.class))
        ),
        @ApiResponse(
            responseCode = "401",
            description = "Token is invalid or expired",
            content = @Content(schema = @Schema(implementation = ErrorResponse.class))
        )
    })
    public ResponseEntity<MessageResponseDto> validateToken(@AuthenticationPrincipal UserDetails userDetails) {
        if (userDetails == null) {
            return ResponseEntity.status(401).body(new MessageResponseDto("Token is invalid or expired"));
        }
        logger.debug("Token validation request for user: {}", userDetails.getUsername());
        return ResponseEntity.ok(new MessageResponseDto("Token is valid"));
    }
}
