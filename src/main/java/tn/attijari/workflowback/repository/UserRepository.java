package tn.attijari.workflowback.repository;

import tn.attijari.workflowback.entity.User;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, Long> {
}
