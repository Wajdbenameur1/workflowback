package tn.attijari.workflowback.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.ldap.core.LdapTemplate;
import org.springframework.ldap.support.LdapNameBuilder;
import org.springframework.stereotype.Service;

import javax.naming.directory.*;
import javax.naming.ldap.LdapName;

/**
 * Gère le cycle de vie des utilisateurs dans OpenLDAP :
 *  - création (provisionning lors du POST /api/users)
 *  - mise à jour du mot de passe
 *  - suppression
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LdapUserService {

    private final LdapTemplate ldapTemplate;

    @Value("${spring.ldap.base}")
    private String baseDn;

    // ── DN builder ──────────────────────────────────────────────────────────
    private LdapName userDn(String email) {
        return LdapNameBuilder.newInstance("ou=users")
                .add("mail", email)
                .build();
    }

    // ── Create ──────────────────────────────────────────────────────────────
    public void createUser(String cn, String sn, String givenName, String email, String uid, String clearTextPassword) {
        try {
            Attributes attrs = new BasicAttributes();
            Attribute oc = new BasicAttribute("objectClass");
            oc.add("top");
            oc.add("person");
            oc.add("organizationalPerson");
            oc.add("inetOrgPerson");
            attrs.put(oc);
            attrs.put(new BasicAttribute("cn", cn));
            attrs.put(new BasicAttribute("sn", sn));
            attrs.put(new BasicAttribute("givenName", givenName));
            attrs.put(new BasicAttribute("mail", email));
            attrs.put(new BasicAttribute("uid", uid != null ? uid : email.split("@")[0]));
            attrs.put(new BasicAttribute("userPassword", clearTextPassword));

            ldapTemplate.bind(userDn(email), null, attrs);
            log.info("LDAP: utilisateur créé → {}", email);
        } catch (Exception e) {
            log.error("LDAP: échec création utilisateur {}: {}", email, e.getMessage());
            // On ne bloque pas la création en BDD si LDAP est indisponible
        }
    }

    // ── Update password ─────────────────────────────────────────────────────
    public void updatePassword(String email, String newClearTextPassword) {
        try {
            ModificationItem[] mods = {
                new ModificationItem(DirContext.REPLACE_ATTRIBUTE,
                    new BasicAttribute("userPassword", newClearTextPassword))
            };
            ldapTemplate.modifyAttributes(userDn(email), mods);
            log.info("LDAP: mot de passe mis à jour → {}", email);
        } catch (Exception e) {
            log.error("LDAP: échec mise à jour mot de passe {}: {}", email, e.getMessage());
        }
    }

    // ── Delete ──────────────────────────────────────────────────────────────
    public void deleteUser(String email) {
        try {
            ldapTemplate.unbind(userDn(email));
            log.info("LDAP: utilisateur supprimé → {}", email);
        } catch (Exception e) {
            log.error("LDAP: échec suppression utilisateur {}: {}", email, e.getMessage());
        }
    }
}
