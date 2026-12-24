package com.cloudstoragesystem.data;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<UserAccount, Long> {

    // Expects an email from UserAccount.normalizeEmail.
    Optional<UserAccount> findByEmail(String email);
}
