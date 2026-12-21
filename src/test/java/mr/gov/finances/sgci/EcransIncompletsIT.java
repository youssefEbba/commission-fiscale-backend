package mr.gov.finances.sgci;

import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.ClotureCredit;
import mr.gov.finances.sgci.domain.entity.Entreprise;
import mr.gov.finances.sgci.domain.entity.SousTraitance;
import mr.gov.finances.sgci.domain.entity.Utilisateur;
import mr.gov.finances.sgci.domain.enums.NotificationType;
import mr.gov.finances.sgci.domain.enums.StatutAvenant;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;
import mr.gov.finances.sgci.domain.enums.StatutSousTraitance;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;
import mr.gov.finances.sgci.domain.enums.TypeAvenant;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.ClotureCreditRepository;
import mr.gov.finances.sgci.repository.EntrepriseRepository;
import mr.gov.finances.sgci.repository.NotificationRepository;
import mr.gov.finances.sgci.repository.SousTraitanceRepository;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
import mr.gov.finances.sgci.repository.UtilisationCreditRepository;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.service.AvenantService;
import mr.gov.finances.sgci.service.ClotureCreditService;
import mr.gov.finances.sgci.service.NotificationService;
import mr.gov.finances.sgci.service.SousTraitanceService;
import mr.gov.finances.sgci.web.dto.AvenantDto;
import mr.gov.finances.sgci.web.dto.CreateAvenantRequest;
import mr.gov.finances.sgci.web.dto.ModifierAvenantRequest;
import mr.gov.finances.sgci.web.dto.ModifierSousTraitanceRequest;
import mr.gov.finances.sgci.web.exception.ApiException;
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
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Écrans incomplets relevés par l'analyse technique du 15/12/2026 : devise et bailleur
 * désactivables, notifications supprimables, avenant et sous-traitance corrigeables avant leur
 * prise en charge, proposition de clôture retirable.
 *
 * <p>Les droits sont vérifiés par HTTP ; les règles métier au niveau service, dans une transaction
 * annulée à la fin de chaque test.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@SuppressWarnings({"rawtypes", "unchecked"})
class EcransIncompletsIT {

    private static final String DEMO_CERTIFICAT = "CI-DEMO-SCEN-E";

    @LocalServerPort private int port;
    @Autowired private TestRestTemplate restTemplate;
    @Autowired private UtilisateurRepository utilisateurRepository;
    @Autowired private CertificatCreditRepository certificatRepository;
    @Autowired private UtilisationCreditRepository utilisationRepository;
    @Autowired private EntrepriseRepository entrepriseRepository;
    @Autowired private SousTraitanceRepository sousTraitanceRepository;
    @Autowired private ClotureCreditRepository clotureCreditRepository;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private NotificationService notificationService;
    @Autowired private AvenantService avenantService;
    @Autowired private SousTraitanceService sousTraitanceService;
    @Autowired private ClotureCreditService clotureCreditService;

    // ── devise ─────────────────────────────────────────────────────────────────────────────────

    @Test
    void uneDeviseSeModifieEtSeDesactiveSansChangerDeCode() {
        String admin = token("admin", "admin");
        String ac = token("ac", "123456");
        String code = "T" + (System.nanoTime() % 100_000);
        // L'autorité contractante crée la devise en saisissant une convention ; l'administrateur la gère.
        ResponseEntity<Map> cree = restTemplate.exchange(url("/api/devises"), HttpMethod.POST,
                entity(Map.of("code", code, "libelle", "Devise de test"), ac), Map.class);
        assertThat(cree.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(cree.getBody().get("actif")).isEqualTo(true);
        Object id = cree.getBody().get("id");

        ResponseEntity<Map> modifiee = restTemplate.exchange(url("/api/devises/" + id), HttpMethod.PUT,
                entity(Map.of("code", code, "libelle", "Libellé corrigé", "symbole", "¤"), admin), Map.class);
        assertThat(modifiee.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(modifiee.getBody().get("libelle")).isEqualTo("Libellé corrigé");

        assertThat(restTemplate.exchange(url("/api/devises/" + id), HttpMethod.PUT,
                entity(Map.of("code", "AUTRE", "libelle", "x"), admin), Map.class).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        ResponseEntity<Map> desactivee = restTemplate.exchange(url("/api/devises/" + id + "/actif?actif=false"),
                HttpMethod.PATCH, entity(null, admin), Map.class);
        assertThat(desactivee.getBody().get("actif")).isEqualTo(false);

        // L'autorité contractante crée des devises mais ne les modifie pas.
        assertThat(restTemplate.exchange(url("/api/devises/" + id + "/actif?actif=true"), HttpMethod.PATCH,
                entity(null, ac), Map.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    // ── bailleur ───────────────────────────────────────────────────────────────────────────────

    @Test
    void unBailleurSeDesactiveParLAdministrateurSeulement() {
        String admin = token("admin", "admin");
        List<Map> bailleurs = (List<Map>) restTemplate.exchange(url("/api/bailleurs"), HttpMethod.GET,
                entity(null, admin), List.class).getBody();
        assertThat(bailleurs).isNotEmpty().allSatisfy(b -> assertThat(b.get("actif")).isNotNull());
        Object id = bailleurs.get(0).get("id");

        try {
            ResponseEntity<Map> r = restTemplate.exchange(url("/api/bailleurs/" + id + "/actif?actif=false"),
                    HttpMethod.PATCH, entity(null, admin), Map.class);
            assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
            assertThat(r.getBody().get("actif")).isEqualTo(false);

            assertThat(restTemplate.exchange(url("/api/bailleurs/" + id + "/actif?actif=true"), HttpMethod.PATCH,
                    entity(null, token("ac", "123456")), Map.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        } finally {
            restTemplate.exchange(url("/api/bailleurs/" + id + "/actif?actif=true"), HttpMethod.PATCH,
                    entity(null, admin), Map.class);
        }
    }

    // ── notifications ──────────────────────────────────────────────────────────────────────────

    @Test
    void chacunSupprimeSesNotificationsEtVideCellesQuIlALues() {
        Utilisateur dgb = utilisateurRepository.findByUsername("dgb").orElseThrow();
        Long lue = notificationService.notifyUser(dgb.getId(), NotificationType.SOUS_TRAITANCE, "Test", 1L, "lue", null).getId();
        Long nonLue = notificationService.notifyUser(dgb.getId(), NotificationType.SOUS_TRAITANCE, "Test", 2L, "non lue", null).getId();
        Long aSupprimer = notificationService.notifyUser(dgb.getId(), NotificationType.SOUS_TRAITANCE, "Test", 3L, "à supprimer", null).getId();
        notificationService.markAsRead(lue, dgb.getId());

        String jetonDgb = token("dgb", "123456");
        // Celle d'un autre compte reste introuvable.
        assertThat(restTemplate.exchange(url("/api/notifications/" + aSupprimer), HttpMethod.DELETE,
                entity(null, token("dgi", "123456")), Void.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(restTemplate.exchange(url("/api/notifications/" + aSupprimer), HttpMethod.DELETE,
                entity(null, jetonDgb), Void.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(notificationRepository.findById(aSupprimer)).isEmpty();

        assertThat(restTemplate.exchange(url("/api/notifications"), HttpMethod.DELETE, entity(null, jetonDgb), Map.class)
                .getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        ResponseEntity<Map> vidage = restTemplate.exchange(url("/api/notifications?lues=true"), HttpMethod.DELETE,
                entity(null, jetonDgb), Map.class);
        assertThat(vidage.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(((Number) vidage.getBody().get("supprimees")).longValue()).isGreaterThanOrEqualTo(1);
        assertThat(notificationRepository.findById(lue)).isEmpty();
        assertThat(notificationRepository.findById(nonLue)).isPresent();
        notificationRepository.deleteById(nonLue);
    }

    // ── avenant ────────────────────────────────────────────────────────────────────────────────

    @Test
    @Transactional
    void leDeposantCorrigeOuRetireSonAvenantAvantLaPriseEnCharge() {
        AvenantDto a = avenantService.deposer(depotAvenant(), compte("entreprise"));

        AvenantDto corrige = avenantService.modifier(a.getId(), ModifierAvenantRequest.builder()
                .type(TypeAvenant.FINANCIER).motif("Montants revus")
                .creditExterieurPropose(new BigDecimal("1000")).creditInterieurPropose(BigDecimal.ZERO).build(),
                compte("entreprise"));
        assertThat(corrige.getType()).isEqualTo(TypeAvenant.FINANCIER);
        assertThat(corrige.getMotif()).isEqualTo("Montants revus");

        // Financier sans montants : refusé, comme au dépôt.
        assertThatThrownBy(() -> avenantService.modifier(a.getId(),
                ModifierAvenantRequest.builder().type(TypeAvenant.FINANCIER).build(), compte("entreprise")))
                .isInstanceOf(ApiException.class);
        // Un autre compte que le déposant ne le touche pas.
        assertThatThrownBy(() -> avenantService.retirer(a.getId(), null, compte("ac")))
                .isInstanceOf(ApiException.class);

        assertThat(avenantService.retirer(a.getId(), "Déposé par erreur", compte("entreprise")).getStatut())
                .isEqualTo(StatutAvenant.ANNULE);
        assertThatThrownBy(() -> avenantService.modifier(a.getId(),
                ModifierAvenantRequest.builder().type(TypeAvenant.JURIDIQUE).build(), compte("entreprise")))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Cet avenant est retiré : il ne peut plus être modifié");
    }

    @Test
    @Transactional
    void unAvenantPrisEnChargeNeSeRetirePlus() {
        AvenantDto a = avenantService.deposer(depotAvenant(), compte("entreprise"));
        avenantService.rejeter(a.getId(), "Pièces manquantes", compte("dgtcp"));
        assertThatThrownBy(() -> avenantService.retirer(a.getId(), null, compte("entreprise")))
                .isInstanceOf(ApiException.class);
    }

    // ── sous-traitance ─────────────────────────────────────────────────────────────────────────

    @Test
    @Transactional
    void leTitulaireCorrigeSaDemandeDeSousTraitanceTantQueLaDgtcpNAPasTranche() {
        CertificatCredit c = certificatDemo();
        Entreprise titulaire = c.getEntreprise();
        Entreprise autre = entrepriseRepository.findAll().stream()
                .filter(e -> !e.getId().equals(titulaire.getId())).findFirst().orElseThrow();
        SousTraitance st = sousTraitanceRepository.findByCertificatCreditId(c.getId())
                .orElseGet(() -> SousTraitance.builder().certificatCredit(c).reference("ST-TEST").build());
        st.setStatut(StatutSousTraitance.DEMANDE);
        st.setSousTraitantEntreprise(autre);
        st = sousTraitanceRepository.saveAndFlush(st);
        Long id = st.getId();

        var corrigee = sousTraitanceService.modifierParTitulaire(id, ModifierSousTraitanceRequest.builder()
                .sousTraitantEntrepriseId(autre.getId()).contratEnregistre(true)
                .volumes(new BigDecimal("12")).build(), compte("entreprise"));
        assertThat(corrigee.getVolumes()).isEqualByComparingTo("12");

        st.setStatut(StatutSousTraitance.AUTORISEE);
        sousTraitanceRepository.saveAndFlush(st);
        assertThatThrownBy(() -> sousTraitanceService.modifierParTitulaire(id, ModifierSousTraitanceRequest.builder()
                .sousTraitantEntrepriseId(autre.getId()).build(), compte("entreprise")))
                .isInstanceOf(ApiException.class);
    }

    // ── clôture ────────────────────────────────────────────────────────────────────────────────

    @Test
    @Transactional
    void laDgtcpRetireUnePropositionDeClotureEnAttente() {
        CertificatCredit c = certificatDemo();
        ClotureCredit cc = clotureCreditRepository.findByCertificatCreditId(c.getId())
                .orElseGet(() -> ClotureCredit.builder().certificatCredit(c).reference("CL-TEST").build());
        cc.setDateProposition(Instant.now());
        cc.setApprouvee(null);
        cc.setDateCloture(null);
        cc = clotureCreditRepository.saveAndFlush(cc);
        Long id = cc.getId();

        assertThatThrownBy(() -> clotureCreditService.retirerProposition(id, compte("dgi")))
                .isInstanceOf(ApiException.class);

        cc.setApprouvee(true);
        clotureCreditRepository.saveAndFlush(cc);
        assertThatThrownBy(() -> clotureCreditService.retirerProposition(id, compte("dgtcp")))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("approuvé");

        cc.setApprouvee(null);
        clotureCreditRepository.saveAndFlush(cc);
        clotureCreditService.retirerProposition(id, compte("dgtcp"));
        clotureCreditRepository.flush();
        assertThat(clotureCreditRepository.findById(id)).isEmpty();
        assertThat(certificatRepository.findById(c.getId()).orElseThrow().getStatut())
                .isIn(StatutCertificat.OUVERT, StatutCertificat.MODIFIE);
    }

    @Test
    void retirerUneClotureDemandeLeDroitDePreparation() {
        assertThat(restTemplate.exchange(url("/api/clotures-credit/999999"), HttpMethod.DELETE,
                entity(null, token("dgb", "123456")), Map.class).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(restTemplate.exchange(url("/api/clotures-credit/999999"), HttpMethod.DELETE,
                entity(null, token("dgtcp", "123456")), Map.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    // ── outils ─────────────────────────────────────────────────────────────────────────────────

    private CertificatCredit certificatDemo() {
        CertificatCredit c = certificatRepository.findByNumero(DEMO_CERTIFICAT).orElseThrow();
        c.setStatut(StatutCertificat.OUVERT);
        return certificatRepository.saveAndFlush(c);
    }

    private CreateAvenantRequest depotAvenant() {
        CertificatCredit c = certificatDemo();
        utilisationRepository.findByCertificatCreditId(c.getId()).forEach(u -> {
            u.setStatut(StatutUtilisation.LIQUIDEE);
            utilisationRepository.save(u);
        });
        return CreateAvenantRequest.builder()
                .certificatCreditId(c.getId())
                .type(TypeAvenant.JURIDIQUE)
                .motif("Avenant de test")
                .build();
    }

    private AuthenticatedUser compte(String username) {
        Utilisateur u = utilisateurRepository.findByUsername(username).orElseThrow();
        return new AuthenticatedUser(u.getId(), u.getUsername(), u.getRole());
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
