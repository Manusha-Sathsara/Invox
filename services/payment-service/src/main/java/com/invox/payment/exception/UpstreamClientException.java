package com.invox.payment.exception;

import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;

public class UpstreamClientException extends RuntimeException {

    private final HttpStatusCode status;
    private final ProblemDetail problemDetail;

    public UpstreamClientException(HttpStatusCode status, ProblemDetail problemDetail) {
        super(problemDetail.getDetail() != null ? problemDetail.getDetail() : "Upstream request rejected");
        this.status = status;
        this.problemDetail = problemDetail;
    }

    public HttpStatusCode getStatus() {
        return status;
    }

    public ProblemDetail getProblemDetail() {
        return problemDetail;
    }
}
