package com.example.budget;

import java.sql.SQLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

@RestControllerAdvice(assignableTypes = BudgetApi.class)
class ApiErrors {
    private static final Logger LOG = LoggerFactory.getLogger(ApiErrors.class);

    @ExceptionHandler(BudgetError.class)
    ResponseEntity<ErrorBody> domain(BudgetError error) {
        return response(error.status, error.code, error.getMessage());
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentNotValidException.class,
            HandlerMethodValidationException.class})
    ResponseEntity<ErrorBody> invalid() {
        return response(HttpStatus.BAD_REQUEST, "invalid_request",
                "Use URL-safe IDs and a positive integer amount in cents.");
    }

    @ExceptionHandler({DataAccessException.class, TransactionException.class})
    ResponseEntity<ErrorBody> database(RuntimeException error) {
        if (error instanceof CannotCreateTransactionException || error instanceof TransientDataAccessException) {
            return temporary("temporary_storage_failure");
        }
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null) {
                String state = sql.getSQLState();
                if (state.startsWith("08")) {
                    return temporary("outcome_unknown");
                }
                if (state.startsWith("40") || state.equals("55P03") || state.equals("57014")
                        || state.startsWith("57P")) {
                    return temporary("temporary_storage_failure");
                }
            }
        }
        return unexpected(error);
    }

    @ExceptionHandler(RuntimeException.class)
    ResponseEntity<ErrorBody> unexpected(RuntimeException error) {
        LOG.error("Budget API operation failed", error);
        return response(HttpStatus.INTERNAL_SERVER_ERROR, "unexpected_internal_error",
                "The operation could not be completed.");
    }

    private ResponseEntity<ErrorBody> temporary(String code) {
        return response(HttpStatus.SERVICE_UNAVAILABLE, code, "Retry with the same ID and inputs.");
    }

    private ResponseEntity<ErrorBody> response(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(new ErrorBody(code, message));
    }

    record ErrorBody(String code, String message) {}
}
