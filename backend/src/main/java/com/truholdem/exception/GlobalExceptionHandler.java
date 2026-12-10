package com.truholdem.exception;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import com.truholdem.domain.exception.GameDomainException;
import com.truholdem.domain.exception.GameStateException;
import com.truholdem.domain.exception.InvalidActionException;
import com.truholdem.domain.exception.PlayerNotFoundException;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger logger = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ValidationErrorResponse> handleValidationErrors(
            MethodArgumentNotValidException ex, WebRequest request) {
        
        List<FieldValidationError> fieldErrors = ex.getBindingResult().getFieldErrors()
                .stream()
                .map(error -> new FieldValidationError(
                        error.getField(),
                        error.getRejectedValue(),
                        error.getDefaultMessage()))
                .collect(Collectors.toList());

        logger.warn("Validation failed: {} errors - {}", 
                fieldErrors.size(), 
                fieldErrors.stream().map(FieldValidationError::field).collect(Collectors.joining(", ")));

        ValidationErrorResponse error = new ValidationErrorResponse(
                HttpStatus.BAD_REQUEST.value(),
                "Validation Failed",
                "Request validation failed",
                getPath(request),
                getCorrelationId(),
                fieldErrors
        );

        return ResponseEntity.badRequest().body(error);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ValidationErrorResponse> handleConstraintViolation(
            ConstraintViolationException ex, WebRequest request) {
        
        List<FieldValidationError> fieldErrors = ex.getConstraintViolations()
                .stream()
                .map(violation -> new FieldValidationError(
                        getPropertyName(violation),
                        violation.getInvalidValue(),
                        violation.getMessage()))
                .collect(Collectors.toList());

        logger.warn("Constraint violation: {} errors", fieldErrors.size());

        ValidationErrorResponse error = new ValidationErrorResponse(
                HttpStatus.BAD_REQUEST.value(),
                "Validation Failed",
                "Constraint validation failed",
                getPath(request),
                getCorrelationId(),
                fieldErrors
        );

        return ResponseEntity.badRequest().body(error);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(
            MethodArgumentTypeMismatchException ex, WebRequest request) {
        
        String message = String.format("Parameter '%s' should be of type '%s'",
                ex.getName(),
                ex.getRequiredType() != null ? ex.getRequiredType().getSimpleName() : "unknown");

        logger.warn("Type mismatch: {}", message);

        ErrorResponse error = new ErrorResponse(
                HttpStatus.BAD_REQUEST.value(),
                "Bad Request",
                message,
                getPath(request),
                getCorrelationId()
        );

        return ResponseEntity.badRequest().body(error);
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<ErrorResponse> handleIllegalArgument(
            IllegalArgumentException ex, WebRequest request) {
        logger.warn("Bad request: {}", ex.getMessage());
        
        ErrorResponse error = new ErrorResponse(
            HttpStatus.BAD_REQUEST.value(),
            "Bad Request",
            ex.getMessage(),
            getPath(request),
            getCorrelationId()
        );
        
        return ResponseEntity.badRequest().body(error);
    }

    @ExceptionHandler(IllegalStateException.class)
    public ResponseEntity<ErrorResponse> handleIllegalState(
            IllegalStateException ex, WebRequest request) {
        logger.warn("Invalid state: {}", ex.getMessage());
        
        ErrorResponse error = new ErrorResponse(
            HttpStatus.CONFLICT.value(),
            "Conflict",
            ex.getMessage(),
            getPath(request),
            getCorrelationId()
        );
        
        return ResponseEntity.status(HttpStatus.CONFLICT).body(error);
    }

    /**
     * Two requests changed the same table at the same moment -- two players taking the
     * same seat, typically -- and this one lost. Nothing of it was applied, so it is safe
     * to try again against the table as it now stands.
     */
    @ExceptionHandler(org.springframework.orm.ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<ErrorResponse> handleConcurrentUpdate(
            org.springframework.orm.ObjectOptimisticLockingFailureException ex, WebRequest request) {
        logger.info("Concurrent update refused: {}", ex.getMessage());

        ErrorResponse error = new ErrorResponse(
            HttpStatus.CONFLICT.value(),
            "Conflict",
            "The table changed at the same moment. Please try again.",
            getPath(request),
            getCorrelationId()
        );

        return ResponseEntity.status(HttpStatus.CONFLICT).body(error);
    }

    /**
     * Two requests ended the same hand at the same moment and both tried to settle it: the
     * database keeps one settlement per hand ({@code uk_hand_settlements_game_hand}), so this
     * one was refused and rolled back, and the hand was paid once, by the other. Safe to retry,
     * like any other lost race for a table. Any other broken constraint is a fault.
     */
    @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponse> handleDataIntegrity(
            org.springframework.dao.DataIntegrityViolationException ex, WebRequest request) {
        String detail = String.valueOf(ex.getMostSpecificCause().getMessage()).toLowerCase(Locale.ROOT);
        if (detail.contains("uk_ledger_") || detail.contains("uk_wallet_")) {
            // The ledger's and the wallet's unique keys: the same money movement, request or
            // payment arriving twice at the same moment. The other one went through; this one
            // changed nothing.
            logger.info("A repeated wallet operation was refused by a unique key: {}", detail);
            return ResponseEntity.status(HttpStatus.CONFLICT).body(new ErrorResponse(
                HttpStatus.CONFLICT.value(),
                "Conflict",
                "This was already recorded, or the payment reference is already in use. Refresh to see where it stands.",
                getPath(request),
                getCorrelationId()));
        }
        if (!detail.contains("uk_hand_settlements_game_hand")) {
            return handleGenericException(ex, request);
        }
        logger.info("A second settlement of the same hand was refused: the hand is paid once");

        ErrorResponse error = new ErrorResponse(
            HttpStatus.CONFLICT.value(),
            "Conflict",
            "The table changed at the same moment. Please try again.",
            getPath(request),
            getCorrelationId()
        );

        return ResponseEntity.status(HttpStatus.CONFLICT).body(error);
    }

    /**
     * The chips at a table would not have added up. The change was refused and rolled back --
     * the table is as it was -- and an accounting alert has already been raised with the
     * details; the player is told only that nothing happened.
     */
    @ExceptionHandler(ChipAccountingException.class)
    public ResponseEntity<ErrorResponse> handleChipAccounting(ChipAccountingException ex, WebRequest request) {
        ErrorResponse error = new ErrorResponse(
            HttpStatus.INTERNAL_SERVER_ERROR.value(),
            "Internal Server Error",
            "The table's chips could not be accounted for, so nothing was changed. The problem has been reported.",
            getPath(request),
            getCorrelationId()
        );

        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(error);
    }

    /** Not enough money for what was asked: an answer for the player, not a fault. */
    @ExceptionHandler(InsufficientFundsException.class)
    public ResponseEntity<ErrorResponse> handleInsufficientFunds(InsufficientFundsException ex, WebRequest request) {
        logger.info("Refused for insufficient funds: {}", ex.getMessage());
        ErrorResponse error = new ErrorResponse(
            HttpStatus.CONFLICT.value(),
            "Insufficient funds",
            ex.getMessage(),
            getPath(request),
            getCorrelationId()
        );
        return ResponseEntity.status(HttpStatus.CONFLICT).body(error);
    }

    /** A wrong phone number or password: an answer for the person signing in, not a fault. */
    @ExceptionHandler(InvalidCredentialsException.class)
    public ResponseEntity<ErrorResponse> handleInvalidCredentials(
            InvalidCredentialsException ex, WebRequest request) {
        ErrorResponse error = new ErrorResponse(
            HttpStatus.UNAUTHORIZED.value(),
            "Unauthorized",
            ex.getMessage(),
            getPath(request),
            getCorrelationId()
        );

        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).body(error);
    }

    /** The phone number or username somebody is signing up with is taken. */
    @ExceptionHandler(UserAlreadyExistsException.class)
    public ResponseEntity<ErrorResponse> handleUserAlreadyExists(
            UserAlreadyExistsException ex, WebRequest request) {
        ErrorResponse error = new ErrorResponse(
            HttpStatus.CONFLICT.value(),
            "Conflict",
            ex.getMessage(),
            getPath(request),
            getCorrelationId()
        );

        return ResponseEntity.status(HttpStatus.CONFLICT).body(error);
    }

    /** A session that cannot be renewed, as none can once its account is gone: sign in again. */
    @ExceptionHandler(TokenRefreshException.class)
    public ResponseEntity<ErrorResponse> handleTokenRefresh(
            TokenRefreshException ex, WebRequest request) {
        ErrorResponse error = new ErrorResponse(
            HttpStatus.FORBIDDEN.value(),
            "Forbidden",
            "Your session has ended. Please sign in again.",
            getPath(request),
            getCorrelationId()
        );

        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(error);
    }

    @ExceptionHandler(ChatRateLimitedException.class)
    public ResponseEntity<ErrorResponse> handleChatRateLimited(
            ChatRateLimitedException ex, WebRequest request) {
        logger.debug("Chat rate limited: {}", ex.getMessage());

        ErrorResponse error = new ErrorResponse(
            HttpStatus.TOO_MANY_REQUESTS.value(),
            "Too Many Requests",
            ex.getMessage(),
            getPath(request),
            getCorrelationId()
        );

        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(error);
    }

    @ExceptionHandler(ReactionRateLimitedException.class)
    public ResponseEntity<ErrorResponse> handleReactionRateLimited(
            ReactionRateLimitedException ex, WebRequest request) {
        logger.debug("Reaction rate limited: {}", ex.getMessage());

        ErrorResponse error = new ErrorResponse(
            HttpStatus.TOO_MANY_REQUESTS.value(),
            "Too Many Requests",
            ex.getMessage(),
            getPath(request),
            getCorrelationId()
        );

        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS).body(error);
    }

    @ExceptionHandler(org.springframework.security.access.AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(
            org.springframework.security.access.AccessDeniedException ex, WebRequest request) {
        logger.warn("Forbidden: {}", ex.getMessage());

        ErrorResponse error = new ErrorResponse(
            HttpStatus.FORBIDDEN.value(),
            "Forbidden",
            ex.getMessage(),
            getPath(request),
            getCorrelationId()
        );

        return ResponseEntity.status(HttpStatus.FORBIDDEN).body(error);
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<ErrorResponse> handleNotFound(
            NoSuchElementException ex, WebRequest request) {
        logger.warn("Resource not found: {}", ex.getMessage());
        
        ErrorResponse error = new ErrorResponse(
            HttpStatus.NOT_FOUND.value(),
            "Not Found",
            ex.getMessage(),
            getPath(request),
            getCorrelationId()
        );
        
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(error);
    }

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleResourceNotFound(
            ResourceNotFoundException ex, WebRequest request) {
        logger.warn("Resource not found: {}", ex.getMessage());
        
        ErrorResponse error = new ErrorResponse(
            HttpStatus.NOT_FOUND.value(),
            "Not Found",
            ex.getMessage(),
            getPath(request),
            getCorrelationId()
        );
        
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(error);
    }

    @ExceptionHandler(GameDomainException.class)
    public ResponseEntity<DomainErrorResponse> handleGameDomainException(
            GameDomainException ex, WebRequest request) {
        
        HttpStatus status = switch (ex) {
            case InvalidActionException e -> HttpStatus.BAD_REQUEST;
            case GameStateException e -> HttpStatus.CONFLICT;
            case PlayerNotFoundException e -> HttpStatus.NOT_FOUND;
            default -> HttpStatus.INTERNAL_SERVER_ERROR;
        };

        logger.warn("Domain exception [{}]: {} - {}", 
                ex.getErrorCode(), 
                ex.getClass().getSimpleName(), 
                ex.getMessage());

        DomainErrorResponse error = new DomainErrorResponse(
                status.value(),
                status.getReasonPhrase(),
                ex.getMessage(),
                getPath(request),
                getCorrelationId(),
                ex.getErrorCode(),
                ex.getContext()
        );

        return ResponseEntity.status(status).body(error);
    }

    @ExceptionHandler(GameException.class)
    public ResponseEntity<ErrorResponse> handleGameException(
            GameException ex, WebRequest request) {
        logger.error("Game error: {}", ex.getMessage());
        
        ErrorResponse error = new ErrorResponse(
            ex.getStatus().value(),
            ex.getStatus().getReasonPhrase(),
            ex.getMessage(),
            getPath(request),
            getCorrelationId()
        );
        
        return ResponseEntity.status(ex.getStatus()).body(error);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleUnreadableBody(
            HttpMessageNotReadableException ex, WebRequest request) {
        logger.warn("Unreadable request body: {}", ex.getMessage());

        ErrorResponse error = new ErrorResponse(
            HttpStatus.BAD_REQUEST.value(),
            "Bad Request",
            "The request body could not be read",
            getPath(request),
            getCorrelationId()
        );

        return ResponseEntity.badRequest().body(error);
    }

    /** The caller has gone: there is nobody to answer, and nothing went wrong here. */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public void handleCallerGone(AsyncRequestNotUsableException ex) {
        logger.debug("Caller gone before it was answered: {}", ex.getMessage());
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleGenericException(
            Exception ex, WebRequest request) {
        // An address, method, media type or parameter the API does not have. Spring says
        // what is wrong with the request; it is not a fault of the server's.
        if (ex instanceof org.springframework.web.ErrorResponse refused && refused.getStatusCode().is4xxClientError()) {
            return refuse(refused.getStatusCode(), ex, request);
        }

        logger.error("Unexpected error [correlationId={}]", getCorrelationId(), ex);
        
        ErrorResponse error = new ErrorResponse(
            HttpStatus.INTERNAL_SERVER_ERROR.value(),
            "Internal Server Error",
            "An unexpected error occurred. Please try again later.",
            getPath(request),
            getCorrelationId()
        );
        
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(error);
    }

        private ResponseEntity<ErrorResponse> refuse(HttpStatusCode status, Exception ex, WebRequest request) {
        logger.warn("Refused ({}): {}", status.value(), ex.getMessage());

        HttpStatus named = HttpStatus.resolve(status.value());
        ErrorResponse error = new ErrorResponse(
            status.value(),
            named != null ? named.getReasonPhrase() : "Error",
            ex.getMessage(),
            getPath(request),
            getCorrelationId()
        );

        return ResponseEntity.status(status).body(error);
    }

    private String getPath(WebRequest request) {
        return request.getDescription(false).replace("uri=", "");
    }

    private String getCorrelationId() {
        String correlationId = MDC.get("correlationId");
        return correlationId != null ? correlationId : "unknown";
    }

    private String getPropertyName(ConstraintViolation<?> violation) {
        String path = violation.getPropertyPath().toString();
        int lastDot = path.lastIndexOf('.');
        return lastDot > 0 ? path.substring(lastDot + 1) : path;
    }

    
    public static class ErrorResponse {
        private final LocalDateTime timestamp;
        private final int status;
        private final String error;
        private final String message;
        private final String path;
        private final String correlationId;

        public ErrorResponse(int status, String error, String message, String path, String correlationId) {
            this.timestamp = LocalDateTime.now();
            this.status = status;
            this.error = error;
            this.message = message;
            this.path = path;
            this.correlationId = correlationId;
        }

        public LocalDateTime getTimestamp() { return timestamp; }
        public int getStatus() { return status; }
        public String getError() { return error; }
        public String getMessage() { return message; }
        public String getPath() { return path; }
        public String getCorrelationId() { return correlationId; }
    }

    
    public static class ValidationErrorResponse extends ErrorResponse {
        private final List<FieldValidationError> fieldErrors;

        public ValidationErrorResponse(int status, String error, String message, 
                String path, String correlationId, List<FieldValidationError> fieldErrors) {
            super(status, error, message, path, correlationId);
            this.fieldErrors = fieldErrors;
        }

        public List<FieldValidationError> getFieldErrors() { return fieldErrors; }
    }

    
    public record FieldValidationError(
            String field,
            Object rejectedValue,
            String message
    ) {}

    
    public static class DomainErrorResponse extends ErrorResponse {
        private final String errorCode;
        private final Map<String, Object> context;

        public DomainErrorResponse(int status, String error, String message,
                String path, String correlationId, String errorCode, 
                Map<String, Object> context) {
            super(status, error, message, path, correlationId);
            this.errorCode = errorCode;
            this.context = context != null ? context : Collections.emptyMap();
        }

        public String getErrorCode() { return errorCode; }
        public Map<String, Object> getContext() { return context; }
    }
}
