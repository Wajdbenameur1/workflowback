package tn.attijari.workflowback.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tn.attijari.workflowback.entity.FavoriClient;
import tn.attijari.workflowback.repository.FavoriClientRepository;

import java.util.List;

@Service
@RequiredArgsConstructor
public class FavoriService {

    private final FavoriClientRepository favoriClientRepository;

    @Transactional
    public boolean toggleFavori(Long userId, Long clientId) {
        if (favoriClientRepository.existsByUserIdAndClientId(userId, clientId)) {
            favoriClientRepository.deleteByUserIdAndClientId(userId, clientId);
            return false; // Removed from favorites
        } else {
            FavoriClient fav = FavoriClient.builder()
                    .userId(userId)
                    .clientId(clientId)
                    .build();
            favoriClientRepository.save(fav);
            return true; // Added to favorites
        }
    }

    public List<FavoriClient> getFavorisUtilisateur(Long userId) {
        return favoriClientRepository.findByUserId(userId);
    }

    public boolean estFavori(Long userId, Long clientId) {
        return favoriClientRepository.existsByUserIdAndClientId(userId, clientId);
    }
}
