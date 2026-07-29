package tn.attijari.workflowback.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;
import tn.attijari.workflowback.entity.FavoriClient;

import java.util.List;
import java.util.Optional;

@Repository
public interface FavoriClientRepository extends JpaRepository<FavoriClient, Long> {
    List<FavoriClient> findByUserId(Long userId);
    Optional<FavoriClient> findByUserIdAndClientId(Long userId, Long clientId);
    void deleteByUserIdAndClientId(Long userId, Long clientId);
    boolean existsByUserIdAndClientId(Long userId, Long clientId);
}
