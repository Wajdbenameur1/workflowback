package tn.attijari.workflowback.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import tn.attijari.workflowback.entity.FavoriClient;
import tn.attijari.workflowback.service.FavoriService;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/favoris")
@CrossOrigin(origins = "*")
@RequiredArgsConstructor
public class FavoriController {

    private final FavoriService favoriService;

    @PostMapping("/toggle/{userId}/{clientId}")
    public ResponseEntity<Map<String, Object>> toggleFavori(
            @PathVariable Long userId,
            @PathVariable Long clientId) {
        boolean isFav = favoriService.toggleFavori(userId, clientId);
        Map<String, Object> response = new HashMap<>();
        response.put("isFavorite", isFav);
        response.put("clientId", clientId);
        response.put("userId", userId);
        return ResponseEntity.ok(response);
    }

    @GetMapping("/user/{userId}")
    public ResponseEntity<List<FavoriClient>> getFavorisUtilisateur(@PathVariable Long userId) {
        return ResponseEntity.ok(favoriService.getFavorisUtilisateur(userId));
    }
}
