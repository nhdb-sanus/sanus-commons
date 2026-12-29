package com.i4u.synthi_ai.sanus.commons.web;

import com.i4u.synthi_ai.sanus.commons.error.PlatformException;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.net.URI;
import java.util.Locale;

/** RFC 9457 errors. Runs last: a service can handle its own errors first. */
@Order(Ordered.LOWEST_PRECEDENCE)
@RestControllerAdvice
public class ProblemHandler extends ResponseEntityExceptionHandler {

    private final String service;

    public ProblemHandler(String service) {
        this.service = service;
    }

    @ExceptionHandler(PlatformException.class)
    ProblemDetail refused(PlatformException e) {
        return problem(switch (e.kind()) {
            case UNPROCESSABLE -> HttpStatus.UNPROCESSABLE_CONTENT;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case CONFLICT -> HttpStatus.CONFLICT;
            case TOO_MANY -> HttpStatus.TOO_MANY_REQUESTS;
            case UNAVAILABLE -> HttpStatus.SERVICE_UNAVAILABLE;
        }, e.kind().name(), e.getMessage());
    }

    @ExceptionHandler(ConcurrencyFailureException.class)
    ProblemDetail changed(ConcurrencyFailureException e) {
        return problem(HttpStatus.CONFLICT, "CONFLICT", "Changed by someone else: read again, then retry");
    }

    /** Database details name tables and values: they stay in the log. */
    @ExceptionHandler(DataIntegrityViolationException.class)
    ProblemDetail contradicts(DataIntegrityViolationException e) {
        logger.warn("Database constraint violated", e);
        return problem(HttpStatus.CONFLICT, "CONFLICT", "Conflicts with data already recorded");
    }

    /** The database is down or saturated: the caller may retry, nothing was changed. */
    @ExceptionHandler({CannotCreateTransactionException.class, DataAccessResourceFailureException.class})
    ProblemDetail unavailable(Exception e) {
        logger.warn("Database unavailable: " + e.getMessage());
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "UNAVAILABLE", "Temporarily unavailable: retry later");
    }

    private ProblemDetail problem(HttpStatus status, String code, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(URI.create("urn:" + service + ":error:" + code.toLowerCase(Locale.ROOT)));
        return problem;
    }
}
