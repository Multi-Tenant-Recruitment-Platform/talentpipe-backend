package com.talentpipe.common.exception;

import com.talentpipe.common.exception.ErrorResponse.FieldErrorDetail;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import com.talentpipe.common.exception.InvalidUploadException;
import com.talentpipe.common.exception.UploadLimitExceededException;
import com.talentpipe.common.util.SafeTextNormalizer;
import jakarta.validation.ConstraintViolationException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * Translates every exception that escapes a controller into the platform's
 * uniform error envelope ({@link ErrorResponse}). No other error shape may
 * ever reach a client.
 *
 * <p>Status mapping contract: 400 validation · 401 authentication/token ·
 * 403 authorization · 404 missing OR cross-tenant · 409 conflict ·
 * 422 business rule · 500 unhandled (logged with a correlation id).</p>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    // ------------------------------------------------------------------ 400

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidation(MethodArgumentNotValidException ex,
                                                          HttpServletRequest request) {
        List<FieldErrorDetail> fieldErrors = ex.getBindingResult().getFieldErrors().stream()
                .map(fieldError -> new FieldErrorDetail(fieldError.getField(), messageFor(fieldError)))
                .sorted(Comparator.comparing(FieldErrorDetail::field).thenComparing(FieldErrorDetail::message))
                .toList();
        // message keeps its original "field: message; ..." shape so existing
        // clients are unaffected; fieldErrors is the structured form a form
        // can show next to each input.
        String message = fieldErrors.stream()
                .map(error -> error.field() + ": " + error.message())
                .collect(Collectors.joining("; "));
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ErrorResponse.of(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED, message,
                        request.getRequestURI()).withFieldErrors(fieldErrors));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleUnreadableBody(HttpMessageNotReadableException ex,
                                                              HttpServletRequest request) {
        return envelope(HttpStatus.BAD_REQUEST, ErrorCode.MALFORMED_REQUEST, "Malformed request body", request);
    }

    /**
     * Input that only turns out to be invalid after service-layer
     * normalization (e.g. a name that is nothing but HTML markup). Reported as
     * 400 alongside bean-validation failures, since from the client's point of
     * view it is the same class of problem.
     */
    @ExceptionHandler({InvalidRequestException.class, InvalidUploadException.class})
    public ResponseEntity<ErrorResponse> handleInvalidRequest(InvalidRequestException ex,
                                                              HttpServletRequest request) {
        return envelope(HttpStatus.BAD_REQUEST, ex.getMessage(), request);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ErrorResponse> handleConstraintViolation(ConstraintViolationException ex,
                                                                   HttpServletRequest request) {
        return envelope(HttpStatus.BAD_REQUEST, ErrorCode.VALIDATION_FAILED,
                "Request validation failed", request);
    }

    @ExceptionHandler({MissingServletRequestPartException.class, MissingServletRequestParameterException.class})
    public ResponseEntity<ErrorResponse> handleMissingParameter(Exception ex,
                                                                HttpServletRequest request) {
        return envelope(HttpStatus.BAD_REQUEST, ErrorCode.INVALID_PARAMETER,
                "Required request part or parameter is missing", request);
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ErrorResponse> handleMissingHeader(MissingRequestHeaderException ex,
                                                             HttpServletRequest request) {
        return envelope(HttpStatus.BAD_REQUEST, ErrorCode.MISSING_HEADER,
                "Missing required header: " + ex.getHeaderName(), request);
    }

    /**
     * A path variable or query parameter that cannot be converted to its
     * declared type — {@code /jobs/not-a-uuid}, {@code ?page=abc}. The client
     * sent a malformed request, so this is a 400; without this handler it
     * would fall through to the catch-all and be reported as a 500.
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(MethodArgumentTypeMismatchException ex,
                                                            HttpServletRequest request) {
        return envelope(HttpStatus.BAD_REQUEST, ErrorCode.INVALID_PARAMETER,
                "Invalid value for parameter '" + ex.getName() + "'", request);
    }

    // ------------------------------------------------------------------ 401

    /**
     * Covers Spring Security's {@code BadCredentialsException} (wrong
     * email/password) and any other authentication failure raised from
     * service code. The message stays generic on purpose: never reveal
     * whether the tenant, the user or the password was the wrong part.
     */
    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ErrorResponse> handleAuthentication(AuthenticationException ex,
                                                              HttpServletRequest request) {
        return envelope(HttpStatus.UNAUTHORIZED, ErrorCode.INVALID_CREDENTIALS, "Invalid credentials", request);
    }

    @ExceptionHandler(InvalidTokenException.class)
    public ResponseEntity<ErrorResponse> handleInvalidToken(InvalidTokenException ex,
                                                            HttpServletRequest request) {
        return envelope(HttpStatus.UNAUTHORIZED, ErrorCode.INVALID_TOKEN, "Invalid or expired token", request);
    }

    // ------------------------------------------------------------------ 403

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ErrorResponse> handleAccessDenied(AccessDeniedException ex,
                                                            HttpServletRequest request) {
        return envelope(HttpStatus.FORBIDDEN, "Access denied", request);
    }

    /**
     * Correct credentials but unverified email (PB-001). Deliberately 403 with
     * an actionable message: the caller has already proven credential
     * ownership, so pointing them at the verification email leaks nothing.
     */
    @ExceptionHandler(AccountNotVerifiedException.class)
    public ResponseEntity<ErrorResponse> handleNotVerified(AccountNotVerifiedException ex,
                                                           HttpServletRequest request) {
        return envelope(HttpStatus.FORBIDDEN, ex.getCode(), ex.getMessage(), request);
    }

    /** Brute-force lockout (5 failures → 15 min). Message carries retry timing. */
    @ExceptionHandler(AccountLockedException.class)
    public ResponseEntity<ErrorResponse> handleLocked(AccountLockedException ex,
                                                      HttpServletRequest request) {
        return envelope(HttpStatus.FORBIDDEN, ErrorCode.ACCOUNT_LOCKED, ex.getMessage(), request);
    }

    // ------------------------------------------------------------------ 404

    /**
     * 404 is returned both for genuinely missing resources and for resources
     * owned by another tenant — deliberately indistinguishable so existence
     * does not leak across tenant boundaries.
     */
    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ErrorResponse> handleNotFound(ResourceNotFoundException ex,
                                                        HttpServletRequest request) {
        return envelope(HttpStatus.NOT_FOUND, ex.getMessage(), request);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ErrorResponse> handleNoResource(NoResourceFoundException ex,
                                                          HttpServletRequest request) {
        return envelope(HttpStatus.NOT_FOUND, "Resource not found", request);
    }

    // ------------------------------------------------------------------ 405

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ErrorResponse> handleMethodNotSupported(HttpRequestMethodNotSupportedException ex,
                                                                  HttpServletRequest request) {
        return envelope(HttpStatus.METHOD_NOT_ALLOWED, ex.getMessage(), request);
    }

    // ------------------------------------------------------------------ 409

    @ExceptionHandler(DuplicateResourceException.class)
    public ResponseEntity<ErrorResponse> handleDuplicate(DuplicateResourceException ex,
                                                         HttpServletRequest request) {
        return envelope(HttpStatus.CONFLICT, ex.getMessage(), request);
    }

    /**
     * Backstop for races that slip past application-level uniqueness checks
     * (e.g. two concurrent registrations of the same subdomain) and hit a
     * database constraint instead. The constraint detail stays server-side.
     */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ErrorResponse> handleDataIntegrity(DataIntegrityViolationException ex,
                                                             HttpServletRequest request) {
        return envelope(HttpStatus.CONFLICT, "Request conflicts with existing data", request);
    }

    /** An update based on a version of the resource that is no longer current. */
    @ExceptionHandler(ConcurrentUpdateException.class)
    public ResponseEntity<ErrorResponse> handleConcurrentUpdate(ConcurrentUpdateException ex,
                                                                HttpServletRequest request) {
        return envelope(HttpStatus.CONFLICT, ErrorCode.CONCURRENT_UPDATE, ex.getMessage(), request);
    }

    /** The credentials fit several accounts; {@code details} lists them and carries the token to pick one. */
    @ExceptionHandler(WorkspaceSelectionRequiredException.class)
    public ResponseEntity<ErrorResponse> handleWorkspaceSelection(WorkspaceSelectionRequiredException ex,
                                                                  HttpServletRequest request) {
        HttpStatus status = HttpStatus.CONFLICT;
        return ResponseEntity.status(status)
                .body(ErrorResponse.of(status, ErrorCode.WORKSPACE_SELECTION_REQUIRED,
                                ex.getMessage(), request.getRequestURI())
                        .withDetails(ex.getDetails()));
    }

    /**
     * Backstop for the same situation when it is only detected at flush: two
     * requests read the same version, both pass the service's own version
     * check, and the database lets only the first write through. The loser
     * surfaces here via JPA's {@code @Version} rather than as a 500.
     */
    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ResponseEntity<ErrorResponse> handleOptimisticLock(ObjectOptimisticLockingFailureException ex,
                                                              HttpServletRequest request) {
        return envelope(HttpStatus.CONFLICT, ErrorCode.CONCURRENT_UPDATE,
                "This record was changed by someone else. Reload it and try again.", request);
    }

    // ------------------------------------------------------------------ 413

    /** Multipart file exceeds the configured {@code spring.servlet.multipart.max-file-size}. */
    @ExceptionHandler({MaxUploadSizeExceededException.class, UploadLimitExceededException.class})
    public ResponseEntity<ErrorResponse> handleMaxUploadSize(Exception ex,
                                                             HttpServletRequest request) {
        return envelope(HttpStatus.PAYLOAD_TOO_LARGE,
                "File size exceeds the maximum allowed limit", request);
    }

    // ------------------------------------------------------------------ 415

    /** Uploaded file has an unsupported MIME type (e.g. not image/png, jpeg, svg, webp). */
    @ExceptionHandler(UnsupportedMediaException.class)
    public ResponseEntity<ErrorResponse> handleUnsupportedMedia(UnsupportedMediaException ex,
                                                                HttpServletRequest request) {
        return envelope(HttpStatus.UNSUPPORTED_MEDIA_TYPE, ex.getMessage(), request);
    }

    // ------------------------------------------------------------------ 422

    @ExceptionHandler(BusinessRuleException.class)
    public ResponseEntity<ErrorResponse> handleBusinessRule(BusinessRuleException ex,
                                                            HttpServletRequest request) {
        return envelope(HttpStatus.UNPROCESSABLE_ENTITY, ex.getCode(), ex.getMessage(), request);
    }

    /** An interview stage without a scorecard; {@code details} names the stage, so the client can link to it. */
    @ExceptionHandler(ScorecardRequiredException.class)
    public ResponseEntity<ErrorResponse> handleScorecardRequired(ScorecardRequiredException ex,
                                                                 HttpServletRequest request) {
        HttpStatus status = HttpStatus.UNPROCESSABLE_ENTITY;
        return ResponseEntity.status(status)
                .body(ErrorResponse.of(status, ErrorCode.SCORECARD_REQUIRED, ex.getMessage(), request.getRequestURI())
                        .withDetails(Map.of("stageId", ex.getStageId())));
    }

    // ------------------------------------------------------------------ 500

    /**
     * Last-resort handler. The client receives only an opaque correlation id;
     * the full stack trace is logged server-side under that id so incidents
     * can be traced without leaking internals.
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpected(Exception ex, HttpServletRequest request) {
        String correlationId = UUID.randomUUID().toString();
        log.error("Unhandled exception [correlationId={}] on {} {}",
                correlationId,
                SafeTextNormalizer.forLog(request.getMethod()),
                SafeTextNormalizer.forLog(request.getRequestURI()),
                ex);
        return envelope(HttpStatus.INTERNAL_SERVER_ERROR,
                "An unexpected error occurred. Reference: " + correlationId, request);
    }

    // ------------------------------------------------------------------ util

    /**
     * A value that could not even be converted — {@code FOO} for an enum
     * query parameter, say — carries Spring's conversion message, which names
     * Java types. Say what went wrong instead.
     */
    private static String messageFor(FieldError fieldError) {
        if (!fieldError.isBindingFailure()) {
            return fieldError.getDefaultMessage();
        }
        String raw = String.valueOf(fieldError.getRejectedValue());
        String bounded = raw.length() > 60 ? raw.substring(0, 60) + "..." : raw;
        return "'" + bounded + "' is not an accepted value.";
    }

    /** An envelope with the status's default {@link ErrorCode}. */
    private ResponseEntity<ErrorResponse> envelope(HttpStatus status, String message,
                                                   HttpServletRequest request) {
        return envelope(status, ErrorCode.defaultFor(status), message, request);
    }

    private ResponseEntity<ErrorResponse> envelope(HttpStatus status, ErrorCode code, String message,
                                                   HttpServletRequest request) {
        return ResponseEntity.status(status)
                .body(ErrorResponse.of(status, code, message, request.getRequestURI()));
    }
}
