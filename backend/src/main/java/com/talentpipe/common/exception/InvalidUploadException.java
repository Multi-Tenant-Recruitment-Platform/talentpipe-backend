package com.talentpipe.common.exception;

/** Domain exception for rejected uploaded file content/names (mapped to HTTP 400). */
public class InvalidUploadException extends InvalidRequestException {

    public InvalidUploadException(String message) {
        super(message);
    }
}
