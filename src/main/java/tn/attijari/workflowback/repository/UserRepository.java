package tn.attijari.workflowback.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import tn.attijari.workflowback.entity.Enum.RoleType;
import tn.attijari.workflowback.entity.Users;

import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<Users, Long> {
    Optional<Users> findByEmail(String email);
    Optional<Users> findByEmailIgnoreCase(String email);
    Optional<Users> findByUsername(String username);
    List<Users> findByRole(RoleType role);

    @Query("SELECT DISTINCT u FROM Users u LEFT JOIN FETCH u.profilsMetier")
    List<Users> findAllWithProfilsMetier();

    @Query("SELECT u FROM Users u LEFT JOIN FETCH u.profilsMetier WHERE u.id = :id")
    Optional<Users> findByIdWithProfilsMetier(@Param("id") Long id);
}
