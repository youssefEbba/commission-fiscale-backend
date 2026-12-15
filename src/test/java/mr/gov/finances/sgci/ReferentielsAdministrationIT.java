package mr.gov.finances.sgci;

import mr.gov.finances.sgci.domain.entity.Entreprise;
import mr.gov.finances.sgci.repository.EntrepriseRepository;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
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

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Les référentiels et l'administration qui n'avaient aucun test : devises, groupements, taxes
 * douanières, droits des rôles, vérification du NIF auprès de la DGI.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@SuppressWarnings({"rawtypes", "unchecked"})
class ReferentielsAdministrationIT {

    @LocalServerPort private int port;
    @Autowired private TestRestTemplate restTemplate;
    @Autowired private UtilisateurRepository utilisateurRepository;
    @Autowired private EntrepriseRepository entrepriseRepository;

    // ── devises ────────────────────────────────────────────────────────────────────────────────

    @Test
    void uneDeviseExigeUnLibelleEtUnCodeUnique() {
        String ac = token("ac");
        String code = "T" + (System.nanoTime() % 100000);
        assertThat(post("/api/devises", Map.of("code", code, "libelle", "Devise test"), ac).getStatusCode())
                .isEqualTo(HttpStatus.CREATED);
        assertThat(post("/api/devises", Map.of("code", code.toLowerCase(), "libelle", "Doublon"), ac).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
        assertThat(post("/api/devises", Map.of("code", code + "X", "libelle", " "), ac).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        List<Map> devises = (List<Map>) restTemplate.exchange(url("/api/devises"), HttpMethod.GET, entity(null, ac), List.class).getBody();
        assertThat(devises).anyMatch(d -> code.equals(d.get("code")) && Boolean.TRUE.equals(d.get("actif")));
    }

    // ── groupements ────────────────────────────────────────────────────────────────────────────

    @Test
    void unGroupementSeCreeSeModifieEtSeSupprime() {
        String ac = token("ac");
        Entreprise chef = entrepriseDe("entreprise");
        Entreprise partenaire = entrepriseDe("test");
        assertThat(chef.getNif()).as("le chef de file de démonstration a un NIF").isNotBlank();

        Map<String, Object> corps = new HashMap<>(Map.of(
                "raisonSociale", "Groupement de test " + System.nanoTime(),
                "actif", true,
                "chefDeFileId", chef.getId(),
                "membreIds", List.of(chef.getId(), partenaire.getId())));

        // Un seul membre : refusé.
        Map<String, Object> seul = new HashMap<>(corps);
        seul.put("membreIds", List.of(chef.getId()));
        assertThat(post("/api/groupements", seul, ac).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        // Le chef de file hors des membres : refusé.
        Map<String, Object> horsMembres = new HashMap<>(corps);
        horsMembres.put("chefDeFileId", -1L);
        assertThat(post("/api/groupements", horsMembres, ac).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        // La DGB n'en crée pas.
        assertThat(post("/api/groupements", corps, token("dgb")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        ResponseEntity<Map> cree = post("/api/groupements", corps, ac);
        assertThat(cree.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        Object id = cree.getBody().get("id");
        assertThat(cree.getBody().get("nifAffiche")).isEqualTo(chef.getNif());

        corps.put("raisonSociale", "Groupement renommé " + System.nanoTime());
        corps.put("actif", false);
        ResponseEntity<Map> modifie = restTemplate.exchange(url("/api/groupements/" + id), HttpMethod.PUT, entity(corps, ac), Map.class);
        assertThat(modifie.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(modifie.getBody().get("actif")).isEqualTo(false);
        List<Map> actifs = (List<Map>) restTemplate.exchange(url("/api/groupements?actifs=true"), HttpMethod.GET,
                entity(null, ac), List.class).getBody();
        assertThat(actifs).noneMatch(g -> id.equals(g.get("id")));

        assertThat(restTemplate.exchange(url("/api/groupements/" + id), HttpMethod.DELETE, entity(null, ac), Void.class)
                .getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(restTemplate.exchange(url("/api/groupements/" + id), HttpMethod.GET, entity(null, ac), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ── taxes douanières ───────────────────────────────────────────────────────────────────────

    @Test
    void uneTaxeDesactiveeSortDesFormulairesEtSeReactive() {
        String admin = token("admin", "admin");
        String code = "TX" + (System.nanoTime() % 1000000);
        Map<String, Object> corps = Map.of("codeTaxe", code.toLowerCase(), "denominationTaxe", "Taxe de test", "ordreAffichage", 99);

        assertThat(post("/api/referentiel-taxes", corps, token("dgd")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        ResponseEntity<Map> creee = post("/api/referentiel-taxes", corps, admin);
        assertThat(creee.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(creee.getBody().get("codeTaxe")).isEqualTo(code);
        Object id = creee.getBody().get("id");
        assertThat(post("/api/referentiel-taxes", corps, admin).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        assertThat(post("/api/referentiel-taxes/" + id + "/desactiver", null, admin).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(taxesActives()).noneMatch(t -> code.equals(t.get("codeTaxe")));
        assertThat(post("/api/referentiel-taxes/" + id + "/activer", null, admin).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(taxesActives()).anyMatch(t -> code.equals(t.get("codeTaxe")));

        assertThat(restTemplate.exchange(url("/api/referentiel-taxes/" + id), HttpMethod.DELETE, entity(null, admin), Void.class)
                .getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    // ── droits des rôles ───────────────────────────────────────────────────────────────────────

    @Test
    void lAdministrateurAccordeEtRetireUnDroitAUnRole() {
        String admin = token("admin", "admin");
        List<Map> catalogue = (List<Map>) restTemplate.exchange(url("/api/admin/permissions"), HttpMethod.GET,
                entity(null, admin), List.class).getBody();
        assertThat(catalogue).anyMatch(p -> "permissions.manage".equals(p.get("code")));
        assertThat(catalogue).noneMatch(p -> "role.create".equals(p.get("code")));

        String droit = "/api/admin/permissions/roles/SOUS_TRAITANT?permissionCode=taux_change.view";
        assertThat(post(droit, null, admin).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(codesDuRole("SOUS_TRAITANT", admin)).contains("taux_change.view");
        // Deux fois : refusé, sans doublon.
        assertThat(post(droit, null, admin).getStatusCode().is4xxClientError()).isTrue();
        assertThat(restTemplate.exchange(url(droit), HttpMethod.DELETE, entity(null, admin), Void.class).getStatusCode())
                .isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(codesDuRole("SOUS_TRAITANT", admin)).doesNotContain("taux_change.view");

        assertThat(post("/api/admin/permissions/roles/DGB?permissionCode=code.inconnu", null, admin)
                .getStatusCode().is4xxClientError()).isTrue();
        assertThat(restTemplate.exchange(url("/api/admin/permissions"), HttpMethod.GET, entity(null, token("dgb")), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    // ── vérification du NIF ────────────────────────────────────────────────────────────────────

    @Test
    void laVerificationDuNifEstReserveeEtSignaleLeServiceDesactive() {
        assertThat(restTemplate.exchange(url("/api/entreprises/verification-dgi?nif=20602865"), HttpMethod.GET,
                entity(null, token("dgb")), Map.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        // Profil de test : dgi.verification-nif.actif=false.
        ResponseEntity<Map> r = restTemplate.exchange(url("/api/entreprises/verification-dgi?nif=20602865"), HttpMethod.GET,
                entity(null, token("admin", "admin")), Map.class);
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(String.valueOf(r.getBody())).contains("désactivée");
    }

    // ── outils ─────────────────────────────────────────────────────────────────────────────────

    private List<Map> taxesActives() {
        return (List<Map>) restTemplate.exchange(url("/api/referentiel-taxes"), HttpMethod.GET,
                entity(null, token("entreprise")), List.class).getBody();
    }

    private List<Object> codesDuRole(String role, String jeton) {
        List<Map> perms = (List<Map>) restTemplate.exchange(url("/api/admin/permissions/roles/" + role), HttpMethod.GET,
                entity(null, jeton), List.class).getBody();
        return perms.stream().map(p -> p.get("code")).toList();
    }

    private Entreprise entrepriseDe(String username) {
        Long id = utilisateurRepository.findByUsername(username).orElseThrow().getEntreprise().getId();
        return entrepriseRepository.findById(id).orElseThrow();
    }

    private ResponseEntity<Map> post(String chemin, Object corps, String jeton) {
        return restTemplate.exchange(url(chemin), HttpMethod.POST, entity(corps, jeton), Map.class);
    }

    private String token(String username) {
        return token(username, "123456");
    }

    private String token(String username, String password) {
        ResponseEntity<Map> r = restTemplate.postForEntity(url("/api/auth/login"),
                entity(Map.of("username", username, "password", password), null), Map.class);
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
