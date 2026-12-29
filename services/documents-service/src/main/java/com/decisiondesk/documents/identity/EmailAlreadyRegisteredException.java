package com.decisiondesk.documents.identity;

import com.decisiondesk.documents.web.ApiException;
import com.decisiondesk.documents.web.ErrorCode;

public class EmailAlreadyRegisteredException extends ApiException {

    public EmailAlreadyRegisteredException() {
        super(ErrorCode.EMAIL_ALREADY_REGISTERED, "An account with this email already exists.");
    }
}
