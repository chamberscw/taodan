package com.loomai.control.common;

import org.junit.jupiter.api.Test;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

class ProblemDetailsAdvisorTest {
    private final ProblemDetailsAdvisor advisor = new ProblemDetailsAdvisor();

    @Test
    void tableFullFromDiskExhaustionReturnsActionable503() {
        DataAccessResourceFailureException error = new DataAccessResourceFailureException("insert failed",
                new SQLException("The table 'change_operation' is full", "HY000", 1114));

        ResponseEntity<ProblemDetailsAdvisor.Problem> response = advisor.unexpected(error, request());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("DATABASE_STORAGE_FULL");
        assertThat(response.getBody().detail()).contains("存储空间不足").contains("1114");
        assertThat(response.getBody().retryable()).isTrue();
        assertThat(response.getBody().traceId()).isEqualTo("trace-test-1");
    }

    @Test
    void lockWaitTimeoutReturnsRetryable503() {
        CannotAcquireLockException error = new CannotAcquireLockException("lock wait",
                new SQLException("Lock wait timeout exceeded; try restarting transaction", "HY000", 1205));

        ResponseEntity<ProblemDetailsAdvisor.Problem> response = advisor.unexpected(error, request());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("DATABASE_LOCK_TIMEOUT");
        assertThat(response.getBody().detail()).contains("1205");
    }

    @Test
    void genericFailureStillReturnsInternalError() {
        ResponseEntity<ProblemDetailsAdvisor.Problem> response = advisor.unexpected(new IllegalStateException("boom"), request());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("INTERNAL_ERROR");
        assertThat(response.getBody().detail()).isEqualTo("An unexpected error occurred");
    }

    @Test
    void expectedApiExceptionIsNotRewritten() {
        ResponseEntity<ProblemDetailsAdvisor.Problem> response = advisor.api(
                ApiException.notFound("RUNTIME_VIEW_NOT_FOUND", "No accepted view"), request());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo("RUNTIME_VIEW_NOT_FOUND");
    }

    private MockHttpServletRequest request() {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v1/projects/p/change-sets");
        request.setAttribute(RequestIdFilter.ATTRIBUTE, "trace-test-1");
        return request;
    }
}
