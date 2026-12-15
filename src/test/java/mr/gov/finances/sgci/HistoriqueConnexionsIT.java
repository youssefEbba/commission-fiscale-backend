package mr.gov.finances.sgci;

import mr.gov.finances.sgci.domain.entity.AuditLog;
import mr.gov.finances.sgci.domain.enums.AuditAction;
import mr.gov.finances.sgci.repository.AuditLogRepository;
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

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Historique des connexions : chaque connexion, échec et déconnexion laisse une trace, consultable
 * avec le droit {@code security.logins.view}. Sur un compte créé pour l'occasion, pour ne bloquer
 * ni déconnecter aucun compte de démonstration.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@SuppressWarnings({"rawtypes", "unchecked"})
class HistoriqueConnexionsIT {

    @LocalServerPort private int port;
    @Autowired private TestRestTemplate restTemplate;
    @Autowired private UtilisateurRepository utilisateurRepository;
    @Autowired private AuditLogRepository auditLogRepository;

    private String compte;

    @AfterEach
    void supprimerLeCompte() {
        if (compte != null) {
            utilisateurRepository.findByUsername(compte).ifPresent(utilisateurRepository::delete);
        }
    }

    @Test
    void connexionEchecEtDeconnexionSontTraces() {
        String admin = token("admin", "admin");
        compte = "hist_" + System.nanoTime();
        ResponseEntity<Map> cree = restTemplate.exchange(url("/api/utilisateurs"), HttpMethod.POST,
                entity(Map.of("username", compte, "nomComplet", "Agent historique",
                        "email", compte + "@exemple.mr", "role", "DGB"), admin), Map.class);
        assertThat(cree.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String motDePasse = cree.getBody().get("motDePasseProvisoire").toString();

        assertThat(login(compte, "pas-le-bon").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        String jeton = token(compte, motDePasse);
        assertThat(restTemplate.exchange(url("/api/auth/logout"), HttpMethod.POST, entity(null, jeton), Void.class)
                .getStatusCode().is2xxSuccessful()).isTrue();

        List<AuditLog> traces = auditLogRepository.findAll().stream()
                .filter(a -> compte.equals(a.getUsername()) && "Connexion".equals(a.getEntityType()))
                .toList();
        assertThat(traces).extracting(AuditLog::getAction)
                .containsExactlyInAnyOrder(AuditAction.LOGIN_ECHEC, AuditAction.LOGIN, AuditAction.LOGOUT);
        AuditLog echec = traces.stream().filter(a -> a.getAction() == AuditAction.LOGIN_ECHEC).findFirst().orElseThrow();
        assertThat(echec.getMotif()).isEqualTo("Mot de passe incorrect");
        assertThat(echec.getObjectSnapshot()).contains("adresse").doesNotContain("pas-le-bon");

        // Consultation par l'administrateur, filtrée sur le compte.
        ResponseEntity<Map> page = restTemplate.exchange(url("/api/audit-logs/connexions?username=" + compte),
                HttpMethod.GET, entity(null, admin), Map.class);
        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map> lignes = (List<Map>) page.getBody().get("content");
        assertThat(lignes).extracting(l -> l.get("action")).containsExactly("LOGOUT", "LOGIN", "LOGIN_ECHEC");

        ResponseEntity<Map> echecs = restTemplate.exchange(
                url("/api/audit-logs/connexions?username=" + compte + "&action=LOGIN_ECHEC"),
                HttpMethod.GET, entity(null, admin), Map.class);
        assertThat((List<Map>) echecs.getBody().get("content")).hasSize(1);
    }

    @Test
    void unIdentifiantInconnuEstTraceSansCompte() {
        String inconnu = "inconnu_" + System.nanoTime();
        assertThat(login(inconnu, "x").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        AuditLog trace = auditLogRepository.findAll().stream()
                .filter(a -> inconnu.equals(a.getUsername()))
                .findFirst().orElseThrow();
        assertThat(trace.getAction()).isEqualTo(AuditAction.LOGIN_ECHEC);
        assertThat(trace.getUserId()).isNull();
        assertThat(trace.getMotif()).isEqualTo("Identifiant inconnu");
    }

    @Test
    void lHistoriqueEstReserveEtNeMelangePasLesActions() {
        // La DGB n'a pas security.logins.view (la DGI le garde : traçabilité, voir SeedRbac).
        String dgb = token("dgb", "123456");
        assertThat(restTemplate.exchange(url("/api/audit-logs/connexions"), HttpMethod.GET, entity(null, dgb), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        String admin = token("admin", "admin");
        assertThat(restTemplate.exchange(url("/api/audit-logs/connexions?action=CREATE"), HttpMethod.GET,
                entity(null, admin), Map.class).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<Map> page = restTemplate.exchange(url("/api/audit-logs/connexions?size=50"), HttpMethod.GET,
                entity(null, admin), Map.class);
        assertThat(page.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<Map> lignes = (List<Map>) page.getBody().get("content");
        assertThat(lignes).isNotEmpty().allSatisfy(l -> assertThat(l.get("entityType")).isEqualTo("Connexion"));
    }

    // --- outils ---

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
