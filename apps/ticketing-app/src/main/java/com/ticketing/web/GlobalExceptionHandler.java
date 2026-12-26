package com.ticketing.web;

import java.util.List;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** The one place where exceptions become HTTP error responses (SPEC 7.1). */
@RestControllerAdvice
class GlobalExceptionHandler {

  @ExceptionHandler(ApiException.class)
  ProblemDetail handleApiException(ApiException exception) {
    return problem(exception.status(), exception.code(), exception.getMessage());
  }

  @ExceptionHandler(MethodArgumentNotValidException.class)
  ProblemDetail handleValidation(MethodArgumentNotValidException exception) {
    ProblemDetail problem =
        problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "The request has invalid fields.");
    List<Map<String, String>> errors =
        exception.getBindingResult().getFieldErrors().stream()
            .map(error ->
                Map.of(
                    "field", error.getField(),
                    "message", String.valueOf(error.getDefaultMessage())))
            .toList();
    problem.setProperty("errors", errors);
    return problem;
  }

  @ExceptionHandler(AccessDeniedException.class)
  ProblemDetail handleAccessDenied(AccessDeniedException exception) {
    return problem(HttpStatus.FORBIDDEN, "FORBIDDEN", "You may not do this.");
  }

  @ExceptionHandler(HttpMessageNotReadableException.class)
  ProblemDetail handleUnreadable(HttpMessageNotReadableException exception) {
    return problem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "The request body is invalid.");
  }

  /** A path value of the wrong type, e.g. /sessions/not-a-uuid. */
  @ExceptionHandler(MethodArgumentTypeMismatchException.class)
  ProblemDetail handleTypeMismatch(MethodArgumentTypeMismatchException exception) {
    return problem(
        HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "A value in the URL has the wrong format.");
  }

  @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
  ProblemDetail handleOptimisticLock(ObjectOptimisticLockingFailureException exception) {
    return problem(
        HttpStatus.PRECONDITION_FAILED,
        "CONFLICT_VERSION",
        "The resource was changed by someone else. Reload it and try again.");
  }

  /** Builds the RFC 7807 body plus our two extra fields. */
  private static ProblemDetail problem(HttpStatus status, String code, String detail) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
    problem.setProperty("code", code);
    problem.setProperty("traceId", MDC.get("requestId"));
    return problem;
  }
}
