package com.decisiondesk.documents.identity;

import com.decisiondesk.documents.web.ApiException;
import com.decisiondesk.documents.web.ErrorCode;

public class InvalidCredentialsException extends ApiException {

    public InvalidCredentialsException() {
        super(ErrorCode.INVALID_CREDENTIALS, "Invalid email or password.");
    }
}
