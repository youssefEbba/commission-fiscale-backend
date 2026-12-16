package mr.gov.finances.sgci;

import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.Entreprise;
import mr.gov.finances.sgci.domain.entity.UtilisationDouaniere;
import mr.gov.finances.sgci.domain.entity.Utilisateur;
import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;
import mr.gov.finances.sgci.domain.enums.TypeUtilisation;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.EntrepriseRepository;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
import mr.gov.finances.sgci.repository.UtilisationCreditRepository;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.service.CertificatCreditService;
import mr.gov.finances.sgci.web.dto.AdminCorrectionCertificatRequest;
import mr.gov.finances.sgci.web.exception.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Correction administrateur du récapitulatif d'un certificat : ce que l'écran annonce doit être
 * ce que le serveur accepte (observation du client, 16 déc. 2026 : « la correction s'applique à
 * certaines parties, mais pas à d'autres »).
 *
 * <p>Récapitulatif de départ : cordon 1000 = (b) 400 + (c) 100 + (d) 500 ; TVA intérieure
 * 200 = (g) 700 − (d) 500.
 */
@SpringBootTest
@ActiveProfiles("test")
class CorrectionAdminRecapitulatifIT {

    @Autowired
    private CertificatCreditService service;

    @Autowired
    private CertificatCreditRepository certificatRepository;

    @Autowired
    private UtilisationCreditRepository utilisationRepository;

    @Autowired
    private EntrepriseRepository entrepriseRepository;

    @Autowired
    private UtilisateurRepository utilisateurRepository;

    private AuthenticatedUser adminSi;
    private Entreprise titulaire;

    @BeforeEach
    void setUp() {
        Utilisateur u = utilisateurRepository.findAll().stream()
                .filter(x -> x.getRole() == Role.ADMIN_SI).findFirst()
                .orElseThrow(() -> new IllegalStateException("Aucun compte ADMIN_SI amorcé"));
        adminSi = new AuthenticatedUser(u.getId(), u.getUsername(), Role.ADMIN_SI);
        titulaire = entrepriseRepository.findAll().stream().findFirst()
                .orElseThrow(() -> new IllegalStateException("Aucune entreprise amorcée"));
    }

    @Test
    @Transactional
    void corrigerDAvecLesLignesLieesMetAJourLAccord() {
        // Sans utilisation, (d) se corrige ; il entraîne (b) dans le cordon et (g) dans la TVA
        // intérieure. Le serveur vérifiait l'égalité du cordon avec l'ancien (d) accordé : la
        // correction était refusée quoi qu'on saisisse.
        CertificatCredit c = certificat();
        AdminCorrectionCertificatRequest req = new AdminCorrectionCertificatRequest();
        req.setTvaImportationDouane(BigDecimal.valueOf(400));
        req.setDroitsEtTaxesDouaneHorsTva(BigDecimal.valueOf(500));
        req.setTvaCollecteeTravaux(BigDecimal.valueOf(600));

        assertThatCode(() -> service.adminCorrectInfo(c.getId(), req, "motif de test", adminSi))
                .doesNotThrowAnyException();

        CertificatCredit apres = certificatRepository.findById(c.getId()).orElseThrow();
        assertThat(apres.getTvaImportationDouaneAccordee())
                .as("le récapitulatif et les états lisent l'accord : il doit suivre la correction")
                .isEqualByComparingTo(BigDecimal.valueOf(400));
        assertThat(apres.getTvaImportationDouane()).isEqualByComparingTo(BigDecimal.valueOf(400));
    }

    @Test
    @Transactional
    void corrigerGSeulEstControle() {
        // (g) fait partie de l'égalité TVA intérieure = g − d. Corrigé seul, il passait sans contrôle.
        CertificatCredit c = certificat();
        AdminCorrectionCertificatRequest req = new AdminCorrectionCertificatRequest();
        req.setTvaCollecteeTravaux(BigDecimal.valueOf(900));

        assertThatThrownBy(() -> service.adminCorrectInfo(c.getId(), req, "motif de test", adminSi))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Récapitulatif incohérent");
    }

    @Test
    @Transactional
    void apresUneUtilisation_bEtCSeCorrigentEnsemble() {
        // Le cordon et (d) sont figés : (b) et (c) restent corrigeables tant que leur somme ne
        // bouge pas. C'est ce que l'écran explique à l'administrateur.
        CertificatCredit c = certificat();
        uneUtilisationSur(c);

        AdminCorrectionCertificatRequest seul = new AdminCorrectionCertificatRequest();
        seul.setDroitsEtTaxesDouaneHorsTva(BigDecimal.valueOf(300));
        assertThatThrownBy(() -> service.adminCorrectInfo(c.getId(), seul, "motif de test", adminSi))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Récapitulatif incohérent");

        AdminCorrectionCertificatRequest ensemble = new AdminCorrectionCertificatRequest();
        ensemble.setDroitsEtTaxesDouaneHorsTva(BigDecimal.valueOf(300));
        ensemble.setTaxesConsommation(BigDecimal.valueOf(200));
        assertThatCode(() -> service.adminCorrectInfo(c.getId(), ensemble, "motif de test", adminSi))
                .doesNotThrowAnyException();
    }

    private CertificatCredit certificat() {
        return certificatRepository.saveAndFlush(CertificatCredit.builder()
                .numero("CI-CORR-ADMIN-" + System.nanoTime())
                .dateEmission(Instant.now())
                .statut(StatutCertificat.EN_CONTROLE)
                .entreprise(titulaire)
                .montantCordon(BigDecimal.valueOf(1000))
                .droitsEtTaxesDouaneHorsTva(BigDecimal.valueOf(400))
                .taxesConsommation(BigDecimal.valueOf(100))
                .tvaImportationDouaneAccordee(BigDecimal.valueOf(500))
                .tvaImportationDouane(BigDecimal.valueOf(500))
                .tvaCollecteeTravaux(BigDecimal.valueOf(700))
                .montantTVAInterieure(BigDecimal.valueOf(200))
                .soldeCordon(BigDecimal.valueOf(500))
                .soldeTVA(BigDecimal.valueOf(200))
                .build());
    }

    private void uneUtilisationSur(CertificatCredit c) {
        UtilisationDouaniere util = new UtilisationDouaniere();
        util.setType(TypeUtilisation.DOUANIER);
        util.setStatut(StatutUtilisation.DEMANDEE);
        util.setDateDemande(Instant.now());
        util.setMontant(BigDecimal.valueOf(100));
        util.setCertificatCredit(c);
        util.setEntreprise(titulaire);
        util.setNumeroDeclaration("DECL-CORR-ADMIN-" + System.nanoTime());
        util.setNumeroBulletin("BUL-CORR-ADMIN-" + System.nanoTime());
        utilisationRepository.saveAndFlush(util);
    }
}
