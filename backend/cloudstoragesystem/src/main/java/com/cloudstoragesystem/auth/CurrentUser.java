package com.cloudstoragesystem.auth;

import java.util.List;

import org.springframework.security.core.userdetails.User;

import com.cloudstoragesystem.data.UserAccount;

// The signed-in user, kept in the session. Spring erases the password hash after login.
public class CurrentUser extends User {

    private static final long serialVersionUID = 1L;

    private final Long id;

    public CurrentUser(UserAccount account) {
        super(account.getEmail(), account.getPasswordHash(), List.of());
        this.id = account.getId();
    }

    public Long getId() {
        return id;
    }
}
