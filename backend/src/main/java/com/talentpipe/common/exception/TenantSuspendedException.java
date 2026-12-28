package com.talentpipe.common.exception;

/**
 * Maps to 403: the account belongs to a company suspended by the platform
 * administrator, so it cannot sign in or continue using its old session.
 */
public class TenantSuspendedException extends RuntimeException {

    public TenantSuspendedException() {
        super("This company account is suspended.");
    }
}
