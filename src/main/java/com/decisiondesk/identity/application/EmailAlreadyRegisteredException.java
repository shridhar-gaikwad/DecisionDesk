package com.decisiondesk.identity.application;

import com.decisiondesk.common.web.ApiException;
import com.decisiondesk.common.web.ErrorCode;

public class EmailAlreadyRegisteredException extends ApiException {

    public EmailAlreadyRegisteredException() {
        super(ErrorCode.EMAIL_ALREADY_REGISTERED, "An account with this email already exists.");
    }
}
