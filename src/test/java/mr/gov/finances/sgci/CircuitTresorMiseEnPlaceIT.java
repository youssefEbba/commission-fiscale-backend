package mr.gov.finances.sgci;

import mr.gov.finances.sgci.domain.circuit.CircuitTresorActivation;
import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.DocumentCertificatCredit;
import mr.gov.finances.sgci.domain.enums.DecisionCorrectionType;
import mr.gov.finances.sgci.domain.enums.ProcessusDocument;
import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.DocumentCertificatCreditRepository;
import mr.gov.finances.sgci.repository.NotificationRepository;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.service.CertificatCreditService;
import mr.gov.finances.sgci.service.DecisionCertificatCreditService;
import mr.gov.finances.sgci.service.document.VisibiliteDocumentService;
import mr.gov.finances.sgci.web.dto.CreateCertificatCreditRequest;
import mr.gov.finances.sgci.web.dto.UpdateCertificatCreditMontantsRequest;
import mr.gov.finances.sgci.web.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Circuit « Trésor » de la mise en place (notes du client, décembre 2026) : la DGTCP instruit seule,
 * ouvre le crédit et transmet le certificat qu'elle a généré au Président, qui le signe. Les autres
 * membres sont notifiés, sans visa à poser. Les dossiers déposés avant gardent l'ancien circuit.
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "sgci.circuit-tresor.actif=true")
class CircuitTresorMiseEnPlaceIT {

    /** EN_CONTROLE, crédits extérieur et intérieur : DGD et DGI concernés dans l'ancien circuit. */
    private static final String CI_EN_CONTROLE = "CI-DEMO-VISAS-DGD-DGI";

    @Autowired private CertificatCreditService service;
    @Autowired private DecisionCertificatCreditService decisionService;
    @Autowired private CertificatCreditRepository certificatRepository;
    @Autowired private DocumentCertificatCreditRepository documentRepository;
    @Autowired private UtilisateurRepository utilisateurRepository;
    @Autowired private VisibiliteDocumentService visibiliteDocumentService;
    @Autowired private CircuitTresorActivation activation;
    @Autowired private NotificationRepository notificationRepository;
    @Autowired private ApplicationContext context;

    @Test
    void lesNouveauxDepots_suiventLeCircuitTresor() {
        assertThat(activation.marqueurDepot()).isTrue();
    }

    @Test
    @Transactional
    void leMarqueurEstPose_quandLeDossierQuitteLeBrouillon() {
        DemandeAdopteeDeTest.Ids depot = DemandeAdopteeDeTest.creer(context);
        var depose = service.create(CreateCertificatCreditRequest.builder().entrepriseId(depot.entrepriseId())
                .demandeCorrectionId(depot.demandeId()).build());
        assertThat(depose.isCircuitTresor()).as("dépôt direct").isTrue();
        CertificatCredit deposeEntite = certificatRepository.findById(depose.getId()).orElseThrow();
        for (String membre : new String[]{"dgb", "dgi", "dgd"}) {
            assertThat(notifications(membre, deposeEntite)).as("%s informé du dépôt", membre)
                    .anyMatch(m -> m.contains("déposée, instruite par le Trésor"));
        }
        assertThat(notifications("dgtcp", deposeEntite)).as("le Trésor reçoit le dépôt comme une tâche")
                .anyMatch(m -> m.contains("à prendre en charge par le Trésor"))
                .noneMatch(m -> m.startsWith("Pour information"));

        DemandeAdopteeDeTest.Ids brouillon = DemandeAdopteeDeTest.creer(context);
        var cree = service.create(CreateCertificatCreditRequest.builder().entrepriseId(brouillon.entrepriseId())
                .demandeCorrectionId(brouillon.demandeId()).brouillon(true).build());
        assertThat(cree.isCircuitTresor()).as("brouillon : circuit pas encore fixé").isFalse();
        assertThat(certificatRepository.findById(cree.getId()).orElseThrow().getCircuitTresor()).isNull();
        assertThat(service.soumettreBrouillon(cree.getId(), compte("ac")).isCircuitTresor())
                .as("brouillon soumis").isTrue();
    }

    @Test
    @Transactional
    void aucunVisa_niDesAutresMembres_niDeLaDgtcp() {
        CertificatCredit c = certificat(true);

        for (String membre : new String[]{"dgi", "dgd"}) {
            assertThatThrownBy(() -> decisionService.saveDecision(c.getId(), DecisionCorrectionType.VISA,
                    null, null, compte(membre)))
                    .as(membre).isInstanceOf(ApiException.class).hasMessageContaining("Trésor instruit seul");
        }
        assertThatThrownBy(() -> decisionService.saveDecision(c.getId(), DecisionCorrectionType.REJET_TEMP,
                "pièce illisible", Set.of("LETTRE_SAISINE"), compte("dgd")))
                .as("rejet temporaire de la DGD").isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> decisionService.saveDecision(c.getId(), DecisionCorrectionType.VISA,
                null, null, compte("dgtcp")))
                .isInstanceOf(ApiException.class).hasMessageContaining("Aucun visa");
    }

    @Test
    @Transactional
    void laPriseEnCharge_revientALaDgtcp() {
        CertificatCredit c = certificat(true);
        c.setStatut(StatutCertificat.ENVOYEE);
        certificatRepository.saveAndFlush(c);

        assertThatThrownBy(() -> service.prendreEnCharge(c.getId(), compte("dgi")))
                .isInstanceOf(ApiException.class).hasMessageContaining("DGTCP");
        assertThat(service.prendreEnCharge(c.getId(), compte("dgtcp")).getStatut())
                .isEqualTo(StatutCertificat.EN_CONTROLE);
    }

    @Test
    @Transactional
    void laDgtcpOuvreEtTransmet_puisLePresidentSigne() throws Exception {
        CertificatCredit c = certificat(true);
        AuthenticatedUser dgtcp = compte("dgtcp");

        assertThatThrownBy(() -> service.ouvrirEtTransmettre(c.getId(), pdf(), dgtcp))
                .as("montants absents").isInstanceOf(ApiException.class).hasMessageContaining("montant");

        renseignerMontants(c);
        assertThatThrownBy(() -> service.ouvrirEtTransmettre(c.getId(), null, dgtcp))
                .as("certificat absent").isInstanceOf(ApiException.class).hasMessageContaining("certificat");
        assertThatThrownBy(() -> service.ouvrirEtTransmettre(c.getId(), pdf(), compte("dgi")))
                .as("autre membre").isInstanceOf(ApiException.class);

        assertThat(service.ouvrirEtTransmettre(c.getId(), pdf(), dgtcp).getStatut())
                .isEqualTo(StatutCertificat.EN_VALIDATION_PRESIDENT);
        assertThat(notifications("president", c)).as("le Président est appelé à signer")
                .anyMatch(m -> m.contains("certificat à signer"));
        assertThat(notifications("dgb", c)).as("étape intermédiaire : pas les autres membres").isEmpty();
        assertThat(notificationsEntreprise(c)).as("l'entreprise n'est pas appelée à signer")
                .noneMatch(m -> m.contains("à signer"));
        assertThat(documentRepository.findByCertificatCreditIdAndCodeDocumentAndActifTrue(c.getId(),
                "CERTIFICAT_CREDIT_A_SIGNER")).isPresent();
        assertThat(service.ouvrirEtTransmettre(c.getId(), pdf(), dgtcp).getStatut())
                .as("double clic").isEqualTo(StatutCertificat.EN_VALIDATION_PRESIDENT);

        assertThatThrownBy(() -> service.updateMontants(c.getId(), UpdateCertificatCreditMontantsRequest.builder()
                .montantCordon(BigDecimal.valueOf(900)).build(), dgtcp))
                .as("montants arrêtés").isInstanceOf(ApiException.class).hasMessageContaining("arrêtés");

        documentRepository.save(DocumentCertificatCredit.builder()
                .codeDocument("CERTIFICAT_CREDIT_IMPOTS").nomFichier("certificat-signe.pdf")
                .chemin("/api/local-files/certificat-signe").dateUpload(Instant.now()).taille(1024L)
                .version(1).actif(true).certificatCredit(c).build());
        assertThat(service.updateStatut(c.getId(), StatutCertificat.OUVERT, compte("president")).getStatut())
                .isEqualTo(StatutCertificat.OUVERT);
        CertificatCredit ouvert = certificatRepository.findById(c.getId()).orElseThrow();
        assertThat(ouvert.getSoldeCordon()).isNotNull();
        assertThat(ouvert.getDateMiseEnPlace()).isNotNull();
        for (String membre : new String[]{"dgb", "dgi", "dgd"}) {
            assertThat(notifications(membre, c)).as("%s informé de l'ouverture", membre).isNotEmpty();
        }
    }

    @Test
    @Transactional
    void unRejetOuvert_bloqueLaTransmission() throws Exception {
        CertificatCredit c = certificat(true);
        renseignerMontants(c);
        decisionService.saveDecision(c.getId(), DecisionCorrectionType.REJET_TEMP, "lettre illisible",
                Set.of("LETTRE_SAISINE"), compte("dgtcp"));

        assertThatThrownBy(() -> service.ouvrirEtTransmettre(c.getId(), pdf(), compte("dgtcp")))
                .isInstanceOf(ApiException.class);
        assertThat(certificatRepository.findById(c.getId()).orElseThrow().getStatut())
                .isEqualTo(StatutCertificat.INCOMPLETE);
    }

    @Test
    void laPieceASigner_neSeMontreJamaisALEntreprise() {
        assertThat(visibiliteDocumentService.visiblePour(ProcessusDocument.MISE_EN_PLACE_CI,
                "CERTIFICAT_CREDIT_A_SIGNER", StatutCertificat.OUVERT, Role.ENTREPRISE)).isFalse();
        assertThat(visibiliteDocumentService.visiblePour(ProcessusDocument.MISE_EN_PLACE_CI,
                "CERTIFICAT_CREDIT_IMPOTS", StatutCertificat.OUVERT, Role.ENTREPRISE)).isTrue();
        assertThat(visibiliteDocumentService.visiblePour(ProcessusDocument.MISE_EN_PLACE_CI,
                "CERTIFICAT_CREDIT_A_SIGNER", StatutCertificat.EN_VALIDATION_PRESIDENT, Role.PRESIDENT)).isTrue();
    }

    @Test
    @Transactional
    void lAncienCircuit_gardeSesVisas() throws Exception {
        CertificatCredit c = certificat(false);
        renseignerMontants(c);

        assertThatThrownBy(() -> service.ouvrirEtTransmettre(c.getId(), pdf(), compte("dgtcp")))
                .isInstanceOf(ApiException.class).hasMessageContaining("ancien circuit");
        // Le certificat de démonstration porte déjà des visas : seul compte ici que le refus propre au
        // circuit Trésor ne s'applique pas.
        for (String membre : new String[]{"dgi", "dgd"}) {
            Throwable refus = catchThrowable(() -> decisionService.saveDecision(c.getId(),
                    DecisionCorrectionType.VISA, null, null, compte(membre)));
            assertThat(refus == null ? "" : refus.getMessage()).as(membre).doesNotContain("Trésor instruit seul");
        }
    }

    // ── fixtures ───────────────────────────────────────────────────────────────────────────────

    private CertificatCredit certificat(boolean circuitTresor) {
        CertificatCredit c = certificatRepository.findByNumero(CI_EN_CONTROLE).orElseThrow();
        c.setStatut(StatutCertificat.EN_CONTROLE);
        c.setCircuitTresor(circuitTresor);
        return certificatRepository.saveAndFlush(c);
    }

    /** Récapitulatif cohérent : e = b + c + d = 1 000 ; h = g − d = 500. */
    private void renseignerMontants(CertificatCredit c) {
        c.setDroitsEtTaxesDouaneHorsTva(BigDecimal.valueOf(600));
        c.setTaxesConsommation(BigDecimal.ZERO);
        c.setTvaImportationDouane(BigDecimal.valueOf(400));
        c.setMontantCordon(BigDecimal.valueOf(1000));
        c.setTvaCollecteeTravaux(BigDecimal.valueOf(900));
        c.setMontantTVAInterieure(BigDecimal.valueOf(500));
        certificatRepository.saveAndFlush(c);
    }

    private java.util.List<String> notifications(String username, CertificatCredit c) {
        Long userId = utilisateurRepository.findByUsername(username).orElseThrow().getId();
        return notificationRepository.findByUtilisateurIdOrderByDateCreationDesc(userId).stream()
                .filter(n -> "CertificatCredit".equals(n.getEntityType()) && c.getId().equals(n.getEntityId()))
                .map(n -> n.getMessage() == null ? "" : n.getMessage())
                .toList();
    }

    private java.util.List<String> notificationsEntreprise(CertificatCredit c) {
        return utilisateurRepository.findAll().stream()
                .filter(u -> u.getEntreprise() != null && u.getEntreprise().getId().equals(c.getEntreprise().getId()))
                .flatMap(u -> notifications(u.getUsername(), c).stream())
                .toList();
    }

    private static MockMultipartFile pdf() {
        return new MockMultipartFile("file", "certificat-a-signer.pdf", "application/pdf",
                "%PDF-1.4\n%test\n".getBytes());
    }

    private AuthenticatedUser compte(String username) {
        var u = utilisateurRepository.findByUsername(username).orElseThrow();
        return new AuthenticatedUser(u.getId(), u.getUsername(), u.getRole());
    }
}
