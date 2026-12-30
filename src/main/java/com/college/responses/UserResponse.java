package com.college.responses;

public class UserResponse extends BasicResponse {
    private final UserDto user;

    public UserResponse(UserDto user) {
        super(true, null);
        this.user = user;
    }

    public UserDto getUser() {
        return user;
    }
}
