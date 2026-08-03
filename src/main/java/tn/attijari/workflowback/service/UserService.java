package tn.attijari.workflowback.service;

import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tn.attijari.workflowback.dto.CreateUserRequest;
import tn.attijari.workflowback.dto.UserDto;
import tn.attijari.workflowback.entity.Enum.RoleType;
import tn.attijari.workflowback.entity.Users;
import tn.attijari.workflowback.repository.UserRepository;

import java.util.ArrayList;
import java.util.List;

@Service
@RequiredArgsConstructor
public class UserService {

    private final UserRepository  userRepository;
    private final PasswordEncoder passwordEncoder;
    private final LdapUserService ldapUserService;

    @Transactional(readOnly = true)
    public List<UserDto> findAll() {
        return userRepository.findAllWithProfilsMetier().stream().map(this::toDto).toList();
    }

    @Transactional(readOnly = true)
    public UserDto findById(Long id) {
        return userRepository.findByIdWithProfilsMetier(id)
                .map(this::toDto)
                .orElseThrow(() -> new RuntimeException("Utilisateur introuvable : " + id));
    }

    @Transactional(readOnly = true)
    public List<UserDto> findAllProfilsMetier() {
        return userRepository.findAllWithProfilsMetier().stream()
                .filter(u -> u.getRole() == RoleType.PROFIL_METIER)
                .map(this::toDto)
                .toList();
    }

    public UserDto create(CreateUserRequest req) {
        Users user = Users.builder()
                .nom(req.nom()).prenom(req.prenom()).post(req.post())
                .email(req.email())
                .username(req.username())
                .password(req.password() != null ? passwordEncoder.encode(req.password()) : null)
                .role(req.role())
                .build();

        Users saved = userRepository.save(user);

        // Lier les profils métier si VALIDATEUR_STRUCTURE
        if (req.role() == RoleType.VALIDATEUR_STRUCTURE && req.profilsMetierIds() != null) {
            List<Users> profils = userRepository.findAllById(req.profilsMetierIds());
            saved.setProfilsMetier(profils);
            userRepository.save(saved);
        }

        // Provisionner dans LDAP (mot de passe en clair requis)
        if (req.password() != null && !req.password().isBlank() && req.email() != null) {
            String cn = req.prenom() + " " + req.nom();
            ldapUserService.createUser(cn, req.nom(), req.prenom(), req.email(), req.username(), req.password());
        }

        return toDto(saved);
    }

    public UserDto update(Long id, CreateUserRequest req) {
        Users user = userRepository.findById(id)
                .orElseThrow(() -> new RuntimeException("Utilisateur introuvable : " + id));

        String oldEmail = user.getEmail();

        user.setNom(req.nom());
        user.setPrenom(req.prenom());
        user.setPost(req.post());
        user.setEmail(req.email());
        user.setUsername(req.username());
        user.setRole(req.role());

        if (req.password() != null && !req.password().isBlank()) {
            user.setPassword(passwordEncoder.encode(req.password()));
            // Sync mot de passe dans LDAP
            String emailForLdap = req.email() != null ? req.email() : oldEmail;
            ldapUserService.updatePassword(emailForLdap, req.password());
        }

        if (req.role() == RoleType.VALIDATEUR_STRUCTURE && req.profilsMetierIds() != null) {
            user.setProfilsMetier(userRepository.findAllById(req.profilsMetierIds()));
        }
        return toDto(userRepository.save(user));
    }

    public void delete(Long id) {
        userRepository.findById(id).ifPresent(user -> {
            if (user.getEmail() != null) {
                ldapUserService.deleteUser(user.getEmail());
            }
        });
        userRepository.deleteById(id);
    }

    private UserDto toDto(Users u) {
        List<Long> pmIds = u.getProfilsMetier() != null
                ? u.getProfilsMetier().stream().map(Users::getId).toList()
                : new ArrayList<>();
        return new UserDto(u.getId(), u.getNom(), u.getPrenom(), u.getPost(), u.getEmail(), u.getUsername(), u.getRole(), pmIds);
    }
}
