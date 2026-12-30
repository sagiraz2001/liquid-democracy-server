package com.college.responses;

import com.college.models.User;

public record UserDto(long id, String email, String fullName, String department) {

    public static UserDto from(User user) {
        return new UserDto(user.id(), user.email(), user.fullName(), user.department());
    }
}
