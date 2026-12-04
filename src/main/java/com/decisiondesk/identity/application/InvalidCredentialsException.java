package com.decisiondesk.identity.application;

import com.decisiondesk.common.web.ApiException;
import com.decisiondesk.common.web.ErrorCode;

public class InvalidCredentialsException extends ApiException {

    public InvalidCredentialsException() {
        super(ErrorCode.INVALID_CREDENTIALS, "Invalid email or password.");
    }
}
