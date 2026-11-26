package com.campusflow.ai;

import com.campusflow.common.exception.ApiException;
import org.springframework.http.HttpStatus;

/** The AI could not help this time (service down, timeout, refusal); the form still works by hand. */
public class AiUnavailableException extends ApiException {

    public AiUnavailableException(String message) {
        super(HttpStatus.SERVICE_UNAVAILABLE, message);
    }
}
