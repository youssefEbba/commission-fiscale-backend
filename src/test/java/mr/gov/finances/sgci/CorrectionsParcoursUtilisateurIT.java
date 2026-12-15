package mr.gov.finances.sgci;

import mr.gov.finances.sgci.repository.UtilisateurRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Problèmes relevés en parcourant l'application compte par compte le 15/12/2026
 * ({@code docs/Constat_parcours_utilisateur_2026-12-15.docx}), côté serveur.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@SuppressWarnings({"rawtypes", "unchecked"})
class CorrectionsParcoursUtilisateurIT {

    @LocalServerPort private int port;
    @Autowired private TestRestTemplate restTemplate;
    @Autowired private UtilisateurRepository utilisateurRepository;

    private final List<String> comptesCrees = new ArrayList<>();

    @AfterEach
    void supprimerLesComptesCrees() {
        comptesCrees.forEach(u -> utilisateurRepository.findByUsername(u).ifPresent(utilisateurRepository::delete));
        comptesCrees.clear();
    }

    // --- Problème 1 : la DGB consulte les crédits et les mises en place, sans pouvoir agir ---

    @Test
    void laDgbConsulteLesCreditsEnLectureSeule() {
        String dgb = token("dgb", "123456");

        assertThat(get("/api/certificats-credit", dgb).getStatusCode()).isEqualTo(HttpStatus.OK);
        ResponseEntity<Map> recherche = restTemplate.exchange(url("/api/certificats-credit/search"),
                HttpMethod.GET, entity(null, dgb), Map.class);
        assertThat(recherche.getStatusCode()).isEqualTo(HttpStatus.OK);

        List<Map> credits = (List<Map>) get("/api/certificats-credit", token("dgtcp", "123456")).getBody();
        assertThat(credits).isNotEmpty();
        Object id = credits.get(0).get("id");
        // Sans corps : une requête invalide serait refusée (400) avant même le contrôle des droits.
        ResponseEntity<Map> statut = restTemplate.exchange(url("/api/certificats-credit/" + id + "/statut?statut=OUVERT"),
                HttpMethod.PATCH, entity(null, dgb), Map.class);
        assertThat(statut.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    // --- Problème 3 : le Trésor et le Budget voient les décisions et les visas des autres membres ---

    @Test
    void leTresorEtLeBudgetVoientLesDecisionsDeLaCommission() {
        List<Map> demandes = (List<Map>) get("/api/demandes-correction", token("dgtcp", "123456")).getBody();
        assertThat(demandes).isNotEmpty();
        Object id = demandes.get(0).get("id");

        for (String compte : List.of("dgtcp", "dgb", "dgi")) {
            String jeton = token(compte, "123456");
            assertThat(get("/api/demandes-correction/" + id + "/decisions", jeton).getStatusCode())
                    .as("décisions vues par %s", compte).isEqualTo(HttpStatus.OK);
            assertThat(get("/api/demandes-correction/" + id + "/visas", jeton).getStatusCode())
                    .as("visas vus par %s", compte).isEqualTo(HttpStatus.OK);
        }
    }

    // --- Problème 8 : sans signature active, la réponse est vide, pas une erreur 404 ---

    @Test
    void sansSignatureActiveLaReponseEstVide() {
        ResponseEntity<String> r = restTemplate.exchange(url("/api/signatures/active?role=COMMISSION_RELAIS"),
                HttpMethod.GET, entity(null, token("president", "123456")), String.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    // --- Problème 2 : création des comptes d'agents ---

    @Test
    void lAdministrateurCreeUnCompteDAgentQuiPeutSeConnecter() {
        String username = nouveauNom("agent_dgb");
        ResponseEntity<Map> r = creer(token("admin", "admin"), username, "DGB", username + "@sharklasers.com");

        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Map utilisateur = (Map) r.getBody().get("utilisateur");
        assertThat(utilisateur.get("role")).isEqualTo("DGB");
        assertThat(utilisateur.get("actif")).isEqualTo(true);
        // Messagerie désactivée en test : le mot de passe est rendu une fois, pour être transmis.
        assertThat(r.getBody().get("emailEnvoye")).isEqualTo(false);
        String motDePasse = (String) r.getBody().get("motDePasseProvisoire");
        assertThat(motDePasse).hasSize(12);

        ResponseEntity<Map> connexion = login(username, motDePasse);
        assertThat(connexion.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(connexion.getBody().get("role")).isEqualTo("DGB");
    }

    @Test
    void lePresidentPeutCreerUnAdministrateur() {
        String username = nouveauNom("agent_admin");
        ResponseEntity<Map> r = creer(token("president", "123456"), username, "ADMIN_SI", username + "@sharklasers.com");
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    @Test
    void unIdentifiantOuUnEMailDejaPrisEstRefuse() {
        String admin = token("admin", "admin");
        String username = nouveauNom("agent_dgi");
        assertThat(creer(admin, username, "DGI", username + "@sharklasers.com").getStatusCode())
                .isEqualTo(HttpStatus.CREATED);

        assertThat(creer(admin, username, "DGI", "autre_" + username + "@sharklasers.com").getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        String autre = nouveauNom("agent_dgi");
        assertThat(creer(admin, autre, "DGI", username + "@sharklasers.com").getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void lesComptesDEntrepriseNeSeCreentPasIci() {
        String username = nouveauNom("agent_ent");
        assertThat(creer(token("admin", "admin"), username, "ENTREPRISE", username + "@sharklasers.com").getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(utilisateurRepository.findByUsername(username)).isEmpty();
    }

    @Test
    void lEMailEstObligatoire() {
        String username = nouveauNom("agent_sans_mail");
        Map<String, Object> corps = new HashMap<>();
        corps.put("username", username);
        corps.put("nomComplet", "Agent sans e-mail");
        corps.put("role", "DGD");
        ResponseEntity<Map> r = restTemplate.exchange(url("/api/utilisateurs"), HttpMethod.POST,
                entity(corps, token("admin", "admin")), Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(utilisateurRepository.findByUsername(username)).isEmpty();
    }

    @Test
    void sansLeDroitDeCreationLaRouteEstFermee() {
        String username = nouveauNom("agent_refuse");
        assertThat(creer(token("dgi", "123456"), username, "DGD", username + "@sharklasers.com").getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(utilisateurRepository.findByUsername(username)).isEmpty();
    }

    // --- outils ---

    private String nouveauNom(String prefixe) {
        String nom = prefixe + "_" + System.nanoTime();
        comptesCrees.add(nom);
        return nom;
    }

    private ResponseEntity<Map> creer(String jeton, String username, String role, String email) {
        Map<String, Object> corps = Map.of("username", username, "nomComplet", "Agent " + username,
                "email", email, "role", role);
        return restTemplate.exchange(url("/api/utilisateurs"), HttpMethod.POST, entity(corps, jeton), Map.class);
    }

    private ResponseEntity<Object> get(String chemin, String jeton) {
        return restTemplate.exchange(url(chemin), HttpMethod.GET, entity(null, jeton), Object.class);
    }

    private ResponseEntity<Map> login(String username, String password) {
        return restTemplate.postForEntity(url("/api/auth/login"),
                entity(Map.of("username", username, "password", password), null), Map.class);
    }

    private String token(String username, String password) {
        ResponseEntity<Map> r = login(username, password);
        assertThat(r.getStatusCode()).as("connexion de %s", username).isEqualTo(HttpStatus.OK);
        return r.getBody().get("token").toString();
    }

    private HttpEntity<?> entity(Object body, String jeton) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (jeton != null) {
            headers.setBearerAuth(jeton);
        }
        return new HttpEntity<>(body, headers);
    }

    private String url(String chemin) {
        return "http://localhost:" + port + chemin;
    }
}
