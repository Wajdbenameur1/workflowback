package tn.attijari.workflowback.service;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;
import tn.attijari.workflowback.entity.Client;
import tn.attijari.workflowback.repository.ClientRepository;

import java.util.*;

@Service
@RequiredArgsConstructor
public class ClientService {

    private final ClientRepository clientRepository;
    private final RestTemplate restTemplate = new RestTemplate();
    private final String fastapiUrl = "http://localhost:8000/analyser-json";

    public List<Client> tousLesClients() {
        return clientRepository.findAll();
    }

    public List<Client> initialiserDonneesDemoBDD() {
        List<Client> demoClients = Arrays.asList(
            Client.builder()
                .nom("Ben Ali").prenom("Mohamed").cin(12345678)
                .genre("M").nationalite("Tunisienne").email("mohamed.benali@gmail.com")
                .telephone("98123456").adresse("Avenue Habib Bourguiba, Tunis")
                .profession("Ingénieur").csp(2.5f)
                .statutArrijariUp(true).entreEnRelation(true)
                .segmentNMR("PARTICULIERS")
                .build(),
            Client.builder()
                .nom("Gharbi").prenom("Sarra").cin(-99) // Anomalie CIN négatif
                .genre("F").nationalite("Tunisienne").email("sarra.gharbi-invalid-mail") // Anomalie email
                .telephone("55123").adresse("xxxx") // Anomalie tel court + adresse placeholder
                .profession("Architecte").csp(1.0f)
                .statutArrijariUp(false).entreEnRelation(true)
                .segmentNMR("PARTICULIERS")
                .build(),
            Client.builder()
                .nom("Trabelsi").prenom("Ahmed").cin(87654321)
                .genre("X").nationalite("Inconnue").email("ahmed.trabelsi@yahoo.fr")
                .telephone("71987654").adresse("n/a") // Anomalie adresse n/a
                .profession("").csp(8.0f) // Anomalie profession manquante
                .statutArrijariUp(true).entreEnRelation(false)
                .segmentNMR("PROFESSIONNELS")
                .build(),
            Client.builder()
                .nom("Meskini").prenom("Amira").cin(12345678) // Anomalie CIN doublon
                .genre("F").nationalite("Tunisienne").email("amira.m@outlook.com")
                .telephone("22446688").adresse("Les Berges du Lac, Tunis")
                .profession("Médecin").csp(3.0f)
                .statutArrijariUp(true).entreEnRelation(true)
                .segmentNMR("PARTICULIERS")
                .build(),
            Client.builder()
                .nom("Jlassi").prenom("Youssef").cin(55443322)
                .genre("M").nationalite("Tunisienne").email("") // Anomalie email manquant
                .telephone("99000111").adresse("Avenue Hédi Chaker, Sfax")
                .profession("Commerçant").csp(15.0f) // Anomalie Isolation Forest CSP élevé
                .statutArrijariUp(false).entreEnRelation(true)
                .segmentNMR("ENTREPRISES")
                .build()
        );
        return clientRepository.saveAll(demoClients);
    }

    public Object analyserClientsBaseDeDonnees(float contamination) {
        List<Client> dbClients = tousLesClients();

        if (dbClients.isEmpty()) {
            Map<String, Object> emptyResult = new HashMap<>();
            emptyResult.put("nb_clients", 0);
            emptyResult.put("nb_clients_avec_anomalie", 0);
            emptyResult.put("nb_anomalies_total", 0);
            emptyResult.put("anomalies_par_colonne", Collections.emptyMap());
            emptyResult.put("clients", Collections.emptyList());
            emptyResult.put("message", "Aucun client n'existe dans la base de données");
            return emptyResult;
        }

        // Convertir les entités Client en format Map pour le DataFrame FastAPI
        List<Map<String, Object>> payload = new ArrayList<>();
        for (Client c : dbClients) {
            Map<String, Object> map = new HashMap<>();
            map.put("ID", c.getId());
            map.put("Nom", c.getNom() != null ? c.getNom() : "");
            map.put("Prénom", c.getPrenom() != null ? c.getPrenom() : "");
            map.put("CIN", c.getCin());
            map.put("Email", c.getEmail() != null ? c.getEmail() : "");
            map.put("Téléphone", c.getTelephone() != null ? c.getTelephone() : "");
            map.put("Adresse", c.getAdresse() != null ? c.getAdresse() : "");
            map.put("Genre", c.getGenre() != null ? c.getGenre() : "");
            map.put("Nationalité", c.getNationalite() != null ? c.getNationalite() : "Tunisienne");
            map.put("Date de naissance", c.getDateNaissance() != null ? c.getDateNaissance().toString() : "1990-01-01");
            map.put("Profession", c.getProfession() != null ? c.getProfession() : "");
            map.put("Etat Civil", c.getEtat() != null ? c.getEtat().toString() : "");
            map.put("Statut Arrijari Up", c.getStatutArrijariUp() != null ? c.getStatutArrijariUp() : true);
            map.put("Entré en relation", c.getEntreEnRelation() != null ? c.getEntreEnRelation() : true);
            map.put("Segment (NMR)", c.getSegmentNMR() != null ? c.getSegmentNMR() : "PARTICULIERS");
            map.put("CSP (Catégorie Socio-Pro)", c.getCsp());
            map.put("Marché ID", c.getMarche() != null ? c.getMarche().getId() : 1);
            map.put("Sous-segment ID", c.getSousSegment() != null ? c.getSousSegment().getId() : 10);
            payload.add(map);
        }

        try {
            HttpHeaders headers = new HttpHeaders();
            headers.setContentType(MediaType.APPLICATION_JSON);
            HttpEntity<List<Map<String, Object>>> request = new HttpEntity<>(payload, headers);

            String urlWithParams = fastapiUrl + "?contamination=" + contamination;
            ResponseEntity<Object> response = restTemplate.postForEntity(urlWithParams, request, Object.class);
            return response.getBody();
        } catch (Exception e) {
            System.err.println("Erreur lors de l'appel à l'API FastAPI de détection d'anomalies: " + e.getMessage());
            // En cas d'indisponibilité temporaire du microservice Python, retourner une structure de secours
            return construireStructureSecours(dbClients);
        }
    }

    private Map<String, Object> construireStructureSecours(List<Client> clients) {
        Map<String, Object> result = new HashMap<>();
        List<Map<String, Object>> clientList = new ArrayList<>();
        int anomaliesCount = 0;

        for (Client c : clients) {
            Map<String, Object> clientMap = new HashMap<>();
            clientMap.put("ID", c.getId());
            clientMap.put("Nom", c.getNom());
            clientMap.put("Prénom", c.getPrenom());
            clientMap.put("Email", c.getEmail());
            clientMap.put("Téléphone", c.getTelephone());
            clientMap.put("CIN", c.getCin());
            clientMap.put("Adresse", c.getAdresse());

            List<Map<String, String>> anomaliesDetail = new ArrayList<>();
            if (c.getCin() <= 0) {
                anomaliesDetail.add(createAnomaly("CIN", String.valueOf(c.getCin()), "CIN négatif ou nul (impossible)"));
            }
            if (c.getEmail() == null || c.getEmail().trim().isEmpty() || !c.getEmail().contains("@")) {
                anomaliesDetail.add(createAnomaly("Email", c.getEmail(), "Format d'email invalide ou manquant"));
            }
            if (c.getTelephone() == null || c.getTelephone().length() < 8) {
                anomaliesDetail.add(createAnomaly("Téléphone", c.getTelephone(), "Numéro de téléphone court ou invalide"));
            }

            clientMap.put("anomalies_detail", anomaliesDetail);
            clientMap.put("nb_anomalies", anomaliesDetail.size());
            anomaliesCount += anomaliesDetail.size();
            clientList.add(clientMap);
        }

        result.put("nb_clients", clients.size());
        result.put("nb_clients_avec_anomalie", clientList.size());
        result.put("nb_anomalies_total", anomaliesCount);
        result.put("clients", clientList);
        return result;
    }

    private Map<String, String> createAnomaly(String col, String val, String raison) {
        Map<String, String> m = new HashMap<>();
        m.put("Colonne", col);
        m.put("Valeur", val != null ? val : "");
        m.put("Raison", raison);
        return m;
    }
}
