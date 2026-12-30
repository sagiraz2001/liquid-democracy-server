package com.college.responses;

import com.fasterxml.jackson.annotation.JsonInclude;

public class BasicResponse {
    private boolean success;
    private Integer errorCode;
    /** Optional detail for the user; left out of the JSON when there is none. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String message;

    public BasicResponse() {
    }

    public BasicResponse(boolean success, Integer errorCode) {
        this.success = success;
        this.errorCode = errorCode;
    }

    public boolean isSuccess() {
        return success;
    }

    public void setSuccess(boolean success) {
        this.success = success;
    }

    public Integer getErrorCode() {
        return errorCode;
    }

    public void setErrorCode(Integer errorCode) {
        this.errorCode = errorCode;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }
}
