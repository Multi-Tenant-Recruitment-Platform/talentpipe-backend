package com.talentpipe.common.exception;

/** Domain exception when an uploaded file exceeds category size limits (mapped to HTTP 413). */
public class UploadLimitExceededException extends RuntimeException {

    public UploadLimitExceededException(String message) {
        super(message);
    }
}
