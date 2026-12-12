package com.tripexpense.tracker.repository;

import com.tripexpense.tracker.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface UserRepository extends JpaRepository<User, Long> {
    Optional<User> findByUsername(String username);
    Optional<User> findByUsernameIgnoreCase(String username);
    Optional<User> findByEmail(String email);
    Optional<User> findFirstByEmailIgnoreCase(String email);
    Optional<User> findByUsernameOrEmail(String username, String email);
    Optional<User> findFirstByUsernameIgnoreCaseOrEmailIgnoreCase(String username, String email);
    boolean existsByUsername(String username);
    boolean existsByUsernameIgnoreCase(String username);
}
