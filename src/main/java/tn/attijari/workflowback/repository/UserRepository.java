package tn.attijari.workflowback.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import tn.attijari.workflowback.entity.Users;

import java.util.Optional;

public interface UserRepository extends JpaRepository<Users, Long> {
    Optional<Users> findByEmail(String email);
}
