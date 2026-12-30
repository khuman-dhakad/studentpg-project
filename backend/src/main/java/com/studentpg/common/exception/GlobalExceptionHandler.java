package com.studentpg.common.exception;

import org.springframework.http.HttpStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.ResponseEntity;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import jakarta.validation.ConstraintViolationException;

import java.util.LinkedHashMap;
import java.util.Map;

@RestControllerAdvice
public class GlobalExceptionHandler {
        private static final Logger logger =
        LoggerFactory.getLogger(
                GlobalExceptionHandler.class
        );


    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String,Object>> handleValidationException(
            MethodArgumentNotValidException ex
    ) {

        Map<String, String> errors =
                new LinkedHashMap<>();

        ex.getBindingResult()
                .getFieldErrors()
                .forEach(error ->
                        errors.put(
                                error.getField(),
                                error.getDefaultMessage()
                        )
                );


        Map<String, Object> response =
                new LinkedHashMap<>();

        response.put(
                "success",
                false
        );

        response.put(
                "status",
                HttpStatus.BAD_REQUEST.value()
        );

        response.put(
                "message",
                "Validation Failed"
        );

        response.put(
                "errors",
                errors
        );

        return ResponseEntity
        .badRequest()
        .body(response);
    }

    @ExceptionHandler(IllegalStateException.class)
public ResponseEntity<Map<String, Object>>
handleIllegalStateException(
        IllegalStateException ex
) {

    Map<String, Object> response =
            new LinkedHashMap<>();

    response.put(
            "success",
            false
    );

    response.put(
            "status",
            400
    );

    response.put(
            "message",
            ex.getMessage()
    );

    return ResponseEntity
            .badRequest()
            .body(response);
} 

@ExceptionHandler(IllegalArgumentException.class)
public ResponseEntity<Map<String,Object>>
handleIllegalArgumentException(
        IllegalArgumentException ex
){

    Map<String,Object> response =
            new LinkedHashMap<>();

    response.put(
            "success",
            false
    );

    response.put(
            "status",
            400
    );

    response.put(
            "message",
            ex.getMessage()
    );

    return ResponseEntity
            .badRequest()
            .body(response);
}

@ExceptionHandler({ConstraintViolationException.class, MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class})
public ResponseEntity<Map<String,Object>> handleBadRequestValidation(
        Exception ex
) {
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("success", false);
    response.put("status", 400);
    response.put("message", ex.getMessage());
    return ResponseEntity.badRequest().body(response);
}

@ExceptionHandler(BadCredentialsException.class)
public ResponseEntity<Map<String,Object>>
handleBadCredentials(
        BadCredentialsException ex
){

    Map<String,Object> response =
            new LinkedHashMap<>();

    response.put(
            "success",
            false
    );

    response.put(
            "status",
            401
    );

    response.put(
            "message",
            "Invalid email or password"
    );

    return ResponseEntity
            .status(HttpStatus.UNAUTHORIZED)
            .body(response);
}
 
 
 @ExceptionHandler(AccessDeniedException.class)
public ResponseEntity<Map<String,Object>>
handleAccessDenied(
        AccessDeniedException ex
){

    Map<String,Object> response =
            new LinkedHashMap<>();

    response.put(
            "success",
            false
    );

    response.put(
            "status",
            403
    );

    response.put(
            "message",
            "Access denied"
    );

    return ResponseEntity
            .status(403)
            .body(response);
}
  @ExceptionHandler(DuplicateKeyException.class)
public ResponseEntity<Map<String,Object>>
handleDuplicateKey(
        DuplicateKeyException ex
){

    Map<String,Object> response =
            new LinkedHashMap<>();

    response.put(
            "success",
            false
    );

    response.put(
            "status",
            409
    );

    response.put(
            "message",
            "Duplicate data already exists."
    );

    return ResponseEntity
            .status(409)
            .body(response);
} 
@ExceptionHandler(ConflictException.class)
public ResponseEntity<Map<String, Object>> handleConflict(ConflictException ex) {
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("success", false);
    response.put("status", HttpStatus.CONFLICT.value());
    response.put("message", ex.getMessage());
    return ResponseEntity.status(HttpStatus.CONFLICT).body(response);
}

@ExceptionHandler(OptimisticLockingFailureException.class)
public ResponseEntity<Map<String, Object>> handleOptimisticLock(OptimisticLockingFailureException ex) {
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("success", false);
    response.put("status", HttpStatus.CONFLICT.value());
    response.put("message", "This listing was updated by another request. Please refresh and try again.");
    return ResponseEntity.status(HttpStatus.CONFLICT).body(response);
}

@ExceptionHandler(RateLimitExceededException.class)
public ResponseEntity<Map<String, Object>> handleRateLimitExceeded(RateLimitExceededException ex) {
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("success", false);
    response.put("status", HttpStatus.TOO_MANY_REQUESTS.value());
    response.put("message", ex.getMessage());
    return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
            .header("Retry-After", String.valueOf(ex.getRetryAfterSeconds()))
            .body(response);
}

@ExceptionHandler(MaxUploadSizeExceededException.class)
public ResponseEntity<Map<String,Object>>
handleFileTooLarge(
        MaxUploadSizeExceededException ex
){

    Map<String,Object> response =
            new LinkedHashMap<>();

    response.put(
            "success",
            false
    );

    response.put(
            "status",
            413
    );

    response.put(
            "message",
            "Maximum upload size exceeded."
    );

    return ResponseEntity
            .status(413)
            .body(response);
} 

@ExceptionHandler({ResourceNotFoundException.class, NoResourceFoundException.class, NoHandlerFoundException.class})
public ResponseEntity<Map<String, Object>> handleNotFound(Exception ex) {
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("success", false);
    response.put("status", HttpStatus.NOT_FOUND.value());
    response.put("message", ex instanceof ResourceNotFoundException ? ex.getMessage() : "Resource not found.");
    return ResponseEntity.status(HttpStatus.NOT_FOUND).body(response);
}

@ExceptionHandler(HttpMessageNotReadableException.class)
public ResponseEntity<Map<String, Object>> handleUnreadableMessage(HttpMessageNotReadableException ex) {
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("success", false);
    response.put("status", HttpStatus.BAD_REQUEST.value());
    response.put("message", "Invalid request payload.");
    return ResponseEntity.badRequest().body(response);
}

@ExceptionHandler(ServiceUnavailableException.class)
public ResponseEntity<Map<String, Object>> handleServiceUnavailable(ServiceUnavailableException ex) {
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("success", false);
    response.put("status", HttpStatus.SERVICE_UNAVAILABLE.value());
    response.put("message", ex.getMessage() != null && !ex.getMessage().isBlank()
            ? ex.getMessage()
            : "Service temporarily unavailable. Please try again.");
    return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
            .header("Cache-Control", "no-store")
            .body(response);
}

@ExceptionHandler(HttpMediaTypeNotSupportedException.class)
public ResponseEntity<Map<String, Object>> handleUnsupportedMediaType(HttpMediaTypeNotSupportedException ex) {
    Map<String, Object> response = new LinkedHashMap<>();
    response.put("success", false);
    response.put("status", HttpStatus.UNSUPPORTED_MEDIA_TYPE.value());
    response.put("message", "Unsupported content type.");
    return ResponseEntity.status(HttpStatus.UNSUPPORTED_MEDIA_TYPE).body(response);
}

@ExceptionHandler(Exception.class)
public ResponseEntity<Map<String,Object>>
handleException(
        Exception ex
){

    logger.error(
        "Unhandled exception occurred: {}",
        ex.getMessage(),
        ex
);

    Map<String,Object> response =
            new LinkedHashMap<>();

    response.put(
            "success",
            false
    );

    response.put(
            "status",
            500
    );

    response.put(
            "message",
            "Internal server error."
    );

    return ResponseEntity
            .status(500)
            .body(response);
} 


@ExceptionHandler(SecurityException.class)
public ResponseEntity<Map<String, Object>> handleSecurityException(
        SecurityException ex
) {

    Map<String, Object> response = new LinkedHashMap<>();

    response.put("success", false);
    response.put("status", 403);
    response.put("message", ex.getMessage());

    return ResponseEntity
            .status(HttpStatus.FORBIDDEN)
            .body(response);
}

} 