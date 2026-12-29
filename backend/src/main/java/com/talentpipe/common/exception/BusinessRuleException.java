package com.talentpipe.common.exception;

/**
 * Maps to 422. Thrown when a syntactically valid request violates a business
 * rule (as opposed to 400, which is reserved for malformed/invalid input).
 */
public class BusinessRuleException extends RuntimeException {

    private final ErrorCode code;

    public BusinessRuleException(String message) {
        this(ErrorCode.BUSINESS_RULE, message);
    }

    public BusinessRuleException(ErrorCode code, String message) {
        super(message);
        this.code = code == null ? ErrorCode.BUSINESS_RULE : code;
    }

    public ErrorCode getCode() {
        return code;
    }
}
