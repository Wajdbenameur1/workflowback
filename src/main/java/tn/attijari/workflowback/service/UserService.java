package tn.attijari.workflowback.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import tn.attijari.workflowback.dto.CreateUserRequest;
import tn.attijari.workflowback.dto.UserDto;
import tn.attijari.workflowback.entity.User;
import tn.attijari.workflowback.repository.UserRepository;

import java.util.List;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository userRepository;

    public List<UserDto> findAll() {
        return userRepository.findAll().stream()
                .map(this::toDto)
                .toList();
    }

    public UserDto findById(Long id) {
        return userRepository.findById(id)
                .map(this::toDto)
                .orElseThrow(() -> new RuntimeException("Utilisateur introuvable : " + id));
    }

    public UserDto create(CreateUserRequest req) {
        User user = User.builder()
                .nom(req.nom())
                .prenom(req.prenom())
                .post(req.post())
                .role(req.role())
                .build();
        return toDto(userRepository.save(user));
    }

    public UserDto update(Long id, CreateUserRequest req) {
        User user = userRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Utilisateur introuvable : " + id));
        user.setNom(req.nom());
        user.setPrenom(req.prenom());
        user.setPost(req.post());
        user.setRole(req.role());
        return toDto(userRepository.save(user));
    }

    public void delete(Long id) {
        userRepository.deleteById(id);
    }

    private UserDto toDto(User u) {
        return new UserDto(u.getId(), u.getNom(), u.getPrenom(), u.getPost(), u.getRole());
    }
}
