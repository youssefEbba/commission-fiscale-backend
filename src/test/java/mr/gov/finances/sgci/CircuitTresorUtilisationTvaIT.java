package mr.gov.finances.sgci;

import mr.gov.finances.sgci.domain.document.OuvertureDocumentsPolicy;
import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.DocumentUtilisationCredit;
import mr.gov.finances.sgci.domain.entity.UtilisationCredit;
import mr.gov.finances.sgci.domain.entity.UtilisationTVAInterieure;
import mr.gov.finances.sgci.domain.enums.DecisionCorrectionType;
import mr.gov.finances.sgci.domain.enums.ProcessusDocument;
import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;
import mr.gov.finances.sgci.domain.enums.TypeUtilisation;
import mr.gov.finances.sgci.domain.entity.DocumentRequirement;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.DocumentRequirementRepository;
import mr.gov.finances.sgci.repository.DocumentUtilisationCreditRepository;
import mr.gov.finances.sgci.repository.TvaDeductibleStockRepository;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
import mr.gov.finances.sgci.repository.UtilisationCreditRepository;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.service.UtilisationCreditService;
import mr.gov.finances.sgci.service.document.VisibiliteDocumentService;
import mr.gov.finances.sgci.web.dto.CreateUtilisationCreditRequest;
import mr.gov.finances.sgci.web.dto.UtilisationCreditDto;
import mr.gov.finances.sgci.web.exception.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Circuit « Trésor » d'une utilisation en TVA intérieure : la DGTCP valide, la DGI vise la
 * liquidation (note de service du 23/12/2026, P6), la DGTCP saisit la quittance DGI, apure, génère le
 * certificat et le transmet au Président.
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "sgci.circuit-tresor.actif=true")
class CircuitTresorUtilisationTvaIT {

    private static final String DEMO_CERTIFICAT = "CI-DEMO-SCEN-E";

    @Autowired private UtilisationCreditService service;
    @Autowired private mr.gov.finances.sgci.service.DecisionUtilisationCreditService decisionService;
    @Autowired private UtilisationCreditRepository utilisationRepository;
    @Autowired private CertificatCreditRepository certificatRepository;
    @Autowired private DocumentUtilisationCreditRepository documentRepository;
    @Autowired private TvaDeductibleStockRepository stockRepository;
    @Autowired private UtilisateurRepository utilisateurRepository;
    @Autowired private VisibiliteDocumentService visibiliteDocumentService;
    @Autowired private DocumentRequirementRepository requirementRepository;

    private AuthenticatedUser dgtcp;
    private AuthenticatedUser dgi;
    private AuthenticatedUser president;
    private CertificatCredit cert;

    @BeforeEach
    void setUp() {
        dgtcp = compte("dgtcp");
        dgi = compte("dgi");
        president = compte("president");
    }

    @Test
    @Transactional
    void leMarqueurEstPose_quandLaDemandeQuitteLeBrouillon() {
        preparerCredit();
        UtilisationCreditDto brouillon = service.create(CreateUtilisationCreditRequest.builder()
                .type(TypeUtilisation.TVA_INTERIEURE).certificatCreditId(cert.getId()).entrepriseId(cert.getEntreprise().getId())
                .numerosFacture(List.of("FAC-TRESOR-" + System.nanoTime())).dateFacture(Instant.now())
                .montantTVAInterieure(BigDecimal.TEN).brouillon(true).build());
        assertThat(brouillon.isCircuitTresor()).as("brouillon : circuit pas encore fixé").isFalse();
        UtilisationCredit enregistre = utilisationRepository.findById(brouillon.getId()).orElseThrow();
        assertThat(enregistre.getCircuitTresor()).isNull();

        requirementRepository.findByProcessusOrderByOrdreAffichageAsc(ProcessusDocument.UTILISATION_CI_TVA_INTERIEURE).stream()
                .filter(DocumentRequirement::estUtilisable)
                .filter(r -> Boolean.TRUE.equals(r.getObligatoire()))
                .forEach(r -> document(enregistre, r.getCodeDocument()));

        assertThat(service.soumettreBrouillon(brouillon.getId(), deposant(enregistre)).isCircuitTresor())
                .as("brouillon soumis").isTrue();
        assertThat(utilisationRepository.findById(brouillon.getId()).orElseThrow().getStatut())
                .isEqualTo(StatutUtilisation.DEMANDEE);
    }

    @Test
    @Transactional
    void laDgiVise_laDgtcpSaisitLaQuittance_apure_puisLePresidentSigne() throws Exception {
        preparerCredit();
        UtilisationTVAInterieure u = tva(true, StatutUtilisation.VALIDEE, BigDecimal.valueOf(400));
        Instant hier = Instant.now().minus(1, ChronoUnit.DAYS);

        assertThatThrownBy(() -> service.deposerQuittanceDgi(u.getId(), "QDGI-1", hier, BigDecimal.valueOf(400), pdf(), dgi))
                .as("la quittance reste saisie par la DGTCP").isInstanceOf(ApiException.class).hasMessageContaining("DGTCP");
        assertThatThrownBy(() -> service.deposerQuittanceDgi(u.getId(), "QDGI-1", hier, BigDecimal.valueOf(400), pdf(), dgtcp))
                .as("visa de la DGI obligatoire").isInstanceOf(ApiException.class).hasMessageContaining("visa de la DGI");
        assertThatThrownBy(() -> service.apurerTVAInterieure(u.getId(), null, dgtcp)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.viserLiquidationDgi(u.getId(), null, dgtcp))
                .as("le visa revient à la DGI").isInstanceOf(ApiException.class);
        UtilisationCreditDto visee = service.viserLiquidationDgi(u.getId(), null, dgi);
        assertThat(visee.getStatut()).isEqualTo(StatutUtilisation.VISE);
        assertThat(visee.getDateVisaDgi()).isNotNull();
        assertThat(visee.getVisaDgiPar()).isNotBlank();
        assertThat(service.deposerQuittanceDgi(u.getId(), "QDGI-1", hier, BigDecimal.valueOf(400), pdf(), dgtcp).getStatut())
                .isEqualTo(StatutUtilisation.QUITTANCE_DGI_ENREGISTREE);

        service.apurerTVAInterieure(u.getId(), null, dgtcp);
        assertThat(credit().getSoldeTVA()).isEqualByComparingTo("1600");

        service.reserverNumeroCertificatUtilisation(u.getId(), dgtcp);
        assertThatThrownBy(() -> service.transmettreAuPresident(u.getId(), null, dgtcp))
                .as("certificat à signer obligatoire").isInstanceOf(ApiException.class);
        assertThat(service.transmettreAuPresident(u.getId(), pdf(), dgtcp).getStatut())
                .isEqualTo(StatutUtilisation.TRANSMISE_AU_PRESIDENT);

        UtilisationCredit transmise = utilisationRepository.findById(u.getId()).orElseThrow();
        assertThat(visiblePourEntreprise(transmise, "QUITTANCE_DGI")).as("avant la signature").isFalse();

        document(u, "CERTIFICAT_UTILISATION");
        assertThat(service.emettreCertificatUtilisation(u.getId(), president).getStatut())
                .isEqualTo(StatutUtilisation.CERTIFICAT_EMIS);
        UtilisationCredit emise = utilisationRepository.findById(u.getId()).orElseThrow();
        assertThat(visiblePourEntreprise(emise, "QUITTANCE_DGI")).isTrue();
        assertThat(visiblePourEntreprise(emise, "CERTIFICAT_UTILISATION")).isTrue();
        assertThat(visiblePourEntreprise(emise, "CERTIFICAT_UTILISATION_A_SIGNER")).isFalse();
    }

    @Test
    @Transactional
    void laDgiPeutDemanderUnePiece_etSonVisaEstARefaire() {
        preparerCredit();
        UtilisationTVAInterieure u = tva(true, StatutUtilisation.VALIDEE, BigDecimal.valueOf(400));
        String piece = requirementRepository.findByProcessusOrderByOrdreAffichageAsc(ProcessusDocument.UTILISATION_CI_TVA_INTERIEURE)
                .stream().filter(DocumentRequirement::estUtilisable).findFirst().orElseThrow().getCodeDocument();
        var rejet = decisionService.saveDecision(u.getId(), DecisionCorrectionType.REJET_TEMP, "Facture illisible",
                Set.of(piece), dgi);
        assertThatThrownBy(() -> service.viserLiquidationDgi(u.getId(), null, dgi)).isInstanceOf(ApiException.class);
        decisionService.resolveRejetTemp(rejet.getId(), dgi);
        assertThat(utilisationRepository.findById(u.getId()).orElseThrow().getStatut())
                .as("le Trésor revérifie, puis la DGI vise").isEqualTo(StatutUtilisation.A_RECONTROLER);
    }

    @Test
    @Transactional
    void lAncienCircuit_laisseLaQuittanceALaDgi() throws Exception {
        preparerCredit();
        UtilisationTVAInterieure u = tva(false, StatutUtilisation.VALIDEE, BigDecimal.valueOf(400));
        Instant hier = Instant.now().minus(1, ChronoUnit.DAYS);

        assertThatThrownBy(() -> service.viserLiquidationDgi(u.getId(), null, dgi))
                .isInstanceOf(ApiException.class).hasMessageContaining("ancien circuit");
        assertThatThrownBy(() -> service.deposerQuittanceDgi(u.getId(), "QDGI-2", hier, BigDecimal.valueOf(400), pdf(), dgtcp))
                .isInstanceOf(ApiException.class).hasMessageContaining("DGI");
        assertThat(service.deposerQuittanceDgi(u.getId(), "QDGI-2", hier, BigDecimal.valueOf(400), pdf(), dgi).getStatut())
                .isEqualTo(StatutUtilisation.QUITTANCE_DGI_ENREGISTREE);
    }

    // ── fixtures ───────────────────────────────────────────────────────────────────────────────

    private void preparerCredit() {
        cert = certificatRepository.findByNumero(DEMO_CERTIFICAT).orElseThrow();
        cert.setStatut(StatutCertificat.OUVERT);
        cert.setSoldeCordon(BigDecimal.valueOf(10000));
        cert.setTvaImportationDouane(BigDecimal.valueOf(5000));
        cert.setSoldeTVA(BigDecimal.valueOf(2000));
        certificatRepository.saveAndFlush(cert);
        stockRepository.findByCertificatCreditIdOrderByDateCreationAsc(cert.getId()).forEach(s -> {
            s.setMontantRestant(BigDecimal.ZERO);
            stockRepository.save(s);
        });
    }

    private CertificatCredit credit() {
        return certificatRepository.findById(cert.getId()).orElseThrow();
    }

    private UtilisationTVAInterieure tva(boolean circuitTresor, StatutUtilisation statut, BigDecimal montant) {
        UtilisationTVAInterieure u = new UtilisationTVAInterieure();
        u.setType(TypeUtilisation.TVA_INTERIEURE);
        u.setStatut(statut);
        u.setCircuitTresor(circuitTresor);
        u.setDateDemande(Instant.now());
        u.setMontant(montant);
        u.setMontantTVA(montant);
        u.setNumeroFacture("FAC-TRESOR-" + System.nanoTime());
        u.setDateFacture(Instant.now());
        u.setCertificatCredit(cert);
        u.setEntreprise(cert.getEntreprise());
        return (UtilisationTVAInterieure) utilisationRepository.saveAndFlush(u);
    }

    private boolean visiblePourEntreprise(UtilisationCredit u, String code) {
        return visibiliteDocumentService.visiblePour(ProcessusDocument.UTILISATION_CI_TVA_INTERIEURE, code,
                OuvertureDocumentsPolicy.etat(u), Role.ENTREPRISE);
    }

    private void document(UtilisationCredit u, String code) {
        documentRepository.save(DocumentUtilisationCredit.builder()
                .codeDocument(code).nomFichier(code.toLowerCase() + ".pdf").chemin("/api/local-files/" + code)
                .dateUpload(Instant.now()).taille(1024L).version(1).actif(true).utilisationCredit(u).build());
    }

    private static MockMultipartFile pdf() {
        return new MockMultipartFile("file", "piece.pdf", "application/pdf", "%PDF-1.4\n%test\n".getBytes());
    }

    /** Un compte de l'entreprise titulaire du crédit de démonstration. */
    private AuthenticatedUser deposant(UtilisationCredit u) {
        return utilisateurRepository.findAll().stream()
                .filter(x -> x.getRole() == Role.ENTREPRISE && x.getEntreprise() != null
                        && x.getEntreprise().getId().equals(u.getEntreprise().getId()))
                .findFirst()
                .map(x -> new AuthenticatedUser(x.getId(), x.getUsername(), x.getRole()))
                .orElseThrow(() -> new AssertionError("aucun compte pour l'entreprise du crédit de démonstration"));
    }

    private AuthenticatedUser compte(String username) {
        var u = utilisateurRepository.findByUsername(username).orElseThrow();
        return new AuthenticatedUser(u.getId(), u.getUsername(), u.getRole());
    }
}
