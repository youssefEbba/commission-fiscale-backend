package mr.gov.finances.sgci;

import mr.gov.finances.sgci.domain.circuit.DelaiValidationDouane;
import mr.gov.finances.sgci.domain.document.OuvertureDocumentsPolicy;
import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.DocumentUtilisationCredit;
import mr.gov.finances.sgci.domain.entity.LigneBulletinLiquidation;
import mr.gov.finances.sgci.domain.entity.UtilisationCredit;
import mr.gov.finances.sgci.domain.entity.UtilisationDouaniere;
import mr.gov.finances.sgci.domain.enums.AffectationTaxe;
import mr.gov.finances.sgci.domain.enums.DecisionCorrectionType;
import mr.gov.finances.sgci.domain.enums.ProcessusDocument;
import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;
import mr.gov.finances.sgci.domain.enums.TypeLigneTaxe;
import mr.gov.finances.sgci.domain.enums.TypeUtilisation;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.DocumentUtilisationCreditRepository;
import mr.gov.finances.sgci.repository.LigneBulletinLiquidationRepository;
import mr.gov.finances.sgci.repository.NotificationRepository;
import mr.gov.finances.sgci.repository.TvaDeductibleStockRepository;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
import mr.gov.finances.sgci.repository.UtilisationCreditRepository;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.service.DecisionUtilisationCreditService;
import mr.gov.finances.sgci.service.UtilisationCreditService;
import mr.gov.finances.sgci.service.WorkflowNotificationHelper;
import mr.gov.finances.sgci.service.document.VisibiliteDocumentService;
import mr.gov.finances.sgci.service.utilisation.UtilisationCreditOperations;
import mr.gov.finances.sgci.web.dto.SaisirChequeRequest;
import mr.gov.finances.sgci.web.dto.UtilisationCreditDto;
import mr.gov.finances.sgci.web.exception.ApiException;
import mr.gov.finances.sgci.workflow.WorkflowTransitionException;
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
import static org.assertj.core.api.Assertions.within;

/**
 * Circuit « Trésor » d'une utilisation en douane (note de service du 23/12/2026, P5) : la Douane valide
 * le bulletin sous 48 heures, sinon le système ; la DGTCP instruit et peut demander une correction ; la DGTCP enregistre ses
 * quittances, liquide, génère le certificat et le transmet au Président, dont la signature rend les
 * pièces visibles à l'entreprise.
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "sgci.circuit-tresor.actif=true")
class CircuitTresorUtilisationDouaneIT {

    private static final String DEMO_CERTIFICAT = "CI-DEMO-SCEN-E";
    private static final String QUITTANCE = "[{\"numeroQuittance\":\"QT-1\",\"dateQuittance\":\"2026-12-16T00:00:00Z\",\"montant\":1000}]";

    @Autowired private UtilisationCreditService service;
    @Autowired private UtilisationCreditOperations operations;
    @Autowired private DecisionUtilisationCreditService decisionService;
    @Autowired private UtilisationCreditRepository utilisationRepository;
    @Autowired private CertificatCreditRepository certificatRepository;
    @Autowired private DocumentUtilisationCreditRepository documentRepository;
    @Autowired private LigneBulletinLiquidationRepository ligneRepository;
    @Autowired private TvaDeductibleStockRepository stockRepository;
    @Autowired private UtilisateurRepository utilisateurRepository;
    @Autowired private VisibiliteDocumentService visibiliteDocumentService;
    @Autowired private WorkflowNotificationHelper notificationHelper;
    @Autowired private NotificationRepository notificationRepository;

    private AuthenticatedUser dgtcp;
    private AuthenticatedUser dgd;
    private AuthenticatedUser president;
    private CertificatCredit cert;

    @BeforeEach
    void setUp() {
        dgtcp = compte("dgtcp");
        dgd = compte("dgd");
        president = compte("president");
    }

    @Test
    @Transactional
    void sansCorrection_niPartAPayer_duDepotALaSignature() throws Exception {
        preparerCredit();
        UtilisationDouaniere u = douane(true, AffectationTaxe.AU_CI);

        assertThatThrownBy(() -> service.updateStatut(u.getId(), StatutUtilisation.EN_VERIFICATION, dgtcp))
                .as("le Trésor attend la Douane").isInstanceOf(ApiException.class).hasMessageContaining("Douane");
        assertThatThrownBy(() -> service.updateStatut(u.getId(), StatutUtilisation.VISE, dgtcp))
                .as("pas de raccourci vers la liquidation validée").isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.validerLiquidationTresor(u.getId(), dgtcp))
                .isInstanceOf(ApiException.class).hasMessageContaining("attend la validation de la Douane");
        assertThatThrownBy(() -> service.validerBulletinDgd(u.getId(), null, dgtcp))
                .as("la validation revient à la Douane").isInstanceOf(ApiException.class);

        UtilisationCreditDto valide = service.validerBulletinDgd(u.getId(), null, dgd);
        assertThat(valide.getStatut()).isEqualTo(StatutUtilisation.EN_VERIFICATION);
        assertThat(valide.getDateValidationDgd()).isNotNull();
        assertThat(valide.getValidationDgdPar()).isNotBlank();
        assertThat(valide.getValidationDgdAutomatique()).isFalse();
        assertThat(valide.getDateLimiteValidationDgd()).as("plus d'échéance une fois validé").isNull();
        assertThatThrownBy(() -> service.validerBulletinDgd(u.getId(), null, dgd))
                .as("une seule fois").isInstanceOf(ApiException.class).hasMessageContaining("déjà validé");
        assertThatThrownBy(() -> service.visaDgd(u.getId(), "[]", null, dgd))
                .as("pas le visa de l'ancien circuit").isInstanceOf(ApiException.class);

        UtilisationCreditDto vise = service.validerLiquidationTresor(u.getId(), dgtcp);
        assertThat(vise.getStatut()).isEqualTo(StatutUtilisation.VISE);
        assertThat(vise.getTotalPrisEnCharge()).isEqualByComparingTo("1000");
        assertThat(vise.getTotalAPayer()).isEqualByComparingTo("0");

        // Rien à payer : pas de chèque, la DGTCP enregistre ses quittances.
        service.saisirQuittances(u.getId(), QUITTANCE, null, dgtcp);
        service.liquiderDouane(u.getId(), dgtcp);
        assertThat(credit().getSoldeCordon()).isEqualByComparingTo("9300");          // 10 000 − (1 000 − 300)
        assertThat(credit().getTvaImportationDouane()).isEqualByComparingTo("4700");  // 5 000 − 300

        assertThatThrownBy(() -> service.transmettreAuPresident(u.getId(), pdf(), dgtcp))
                .as("numéro non réservé").isInstanceOf(ApiException.class).hasMessageContaining("numéro");
        assertThat(service.reserverNumeroCertificatUtilisation(u.getId(), dgtcp).getNumeroCertificatUtilisation())
                .isNotBlank();
        assertThatThrownBy(() -> service.transmettreAuPresident(u.getId(), null, dgtcp))
                .as("certificat absent").isInstanceOf(ApiException.class);
        assertThat(service.transmettreAuPresident(u.getId(), pdf(), dgtcp).getStatut())
                .as("sans bulletin annoté : la Douane n'a rien corrigé")
                .isEqualTo(StatutUtilisation.TRANSMISE_AU_PRESIDENT);
        assertThat(documentRepository.findByUtilisationCreditIdAndCodeDocumentAndActifTrue(u.getId(),
                "CERTIFICAT_UTILISATION_A_SIGNER")).isPresent();

        UtilisationCredit transmise = utilisationRepository.findById(u.getId()).orElseThrow();
        assertThat(visiblePourEntreprise(transmise, "QUITTANCE_TRESOR"))
                .as("quittances cachées avant la signature").isFalse();
        assertThat(visiblePourEntreprise(transmise, "CERTIFICAT_UTILISATION")).isFalse();

        document(u, "CERTIFICAT_UTILISATION");
        assertThat(service.emettreCertificatUtilisation(u.getId(), president).getStatut())
                .isEqualTo(StatutUtilisation.CERTIFICAT_EMIS);
        UtilisationCredit emise = utilisationRepository.findById(u.getId()).orElseThrow();
        assertThat(visiblePourEntreprise(emise, "QUITTANCE_TRESOR")).isTrue();
        assertThat(visiblePourEntreprise(emise, "CERTIFICAT_UTILISATION")).isTrue();
        assertThat(visiblePourEntreprise(emise, "CERTIFICAT_UTILISATION_A_SIGNER"))
                .as("la version à signer reste interne").isFalse();

        assertThat(service.cloturer(u.getId(), null, dgtcp).getStatut()).isEqualTo(StatutUtilisation.CLOTUREE);
    }

    @Test
    @Transactional
    void correctionDemandeeALaDouane_puisChequePourLaPartAPayer() throws Exception {
        preparerCredit();
        UtilisationDouaniere u = douane(true, AffectationTaxe.AU_CI);
        service.validerBulletinDgd(u.getId(), null, dgd);

        assertThatThrownBy(() -> service.demanderCorrectionDgd(u.getId(), " ", dgtcp))
                .as("motif obligatoire").isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.demanderCorrectionDgd(u.getId(), "droits", dgd))
                .isInstanceOf(ApiException.class);
        UtilisationCreditDto enCorrection = service.demanderCorrectionDgd(u.getId(), "Droits complémentaires sur le RS", dgtcp);
        assertThat(enCorrection.getStatut()).isEqualTo(StatutUtilisation.EN_CORRECTION_DGD);
        assertThat(enCorrection.getMotifCorrectionDgd()).isEqualTo("Droits complémentaires sur le RS");
        assertThatThrownBy(() -> service.validerLiquidationTresor(u.getId(), dgtcp))
                .as("pendant la correction").isInstanceOf(ApiException.class);

        Long rs = ligne(u, "RS").getId();
        String decisions = "[{\"ligneId\":" + rs + ",\"affectation\":\"A_PAYER\"}]";
        assertThatThrownBy(() -> service.corrigerParDgd(u.getId(), decisions, null, dgd))
                .as("bulletin annoté obligatoire").isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.corrigerParDgd(u.getId(), decisions, pdf(), dgtcp))
                .isInstanceOf(ApiException.class);
        assertThat(service.corrigerParDgd(u.getId(), decisions, pdf(), dgd).getStatut())
                .isEqualTo(StatutUtilisation.EN_VERIFICATION);
        assertThat(documentRepository.findByUtilisationCreditIdAndCodeDocumentAndActifTrue(u.getId(),
                "BULLETIN_ANNOTE")).isPresent();

        // La validation garde l'affectation de la Douane : 100 restent à payer.
        UtilisationCreditDto vise = service.validerLiquidationTresor(u.getId(), dgtcp);
        assertThat(vise.getTotalPrisEnCharge()).isEqualByComparingTo("900");
        assertThat(vise.getTotalAPayer()).isEqualByComparingTo("100");

        assertThatThrownBy(() -> service.saisirQuittances(u.getId(), QUITTANCE, null, dgtcp))
                .as("le chèque d'abord").isInstanceOf(ApiException.class).hasMessageContaining("chèque");
        assertThatThrownBy(() -> service.saisirCheque(u.getId(), SaisirChequeRequest.builder().banqueNom("BMCI")
                .numeroCheque("CHQ-" + System.nanoTime()).montantCheque(BigDecimal.valueOf(60)).build(),
                pdf(), compte("entreprise")))
                .as("chèque inférieur à la part à payer (recette, R07)")
                .isInstanceOf(ApiException.class).hasMessageContaining("inférieur");
        service.saisirCheque(u.getId(), SaisirChequeRequest.builder().banqueNom("BMCI")
                .numeroCheque("CHQ-" + System.nanoTime()).montantCheque(BigDecimal.valueOf(100)).build(),
                pdf(), compte("entreprise"));
        assertThatThrownBy(() -> service.envoyerAuTresor(u.getId(), dgtcp))
                .as("pas d'envoi au Trésor").isInstanceOf(ApiException.class);
        assertThat(service.saisirQuittances(u.getId(), QUITTANCE, null, dgtcp).getStatut())
                .isEqualTo(StatutUtilisation.QUITTANCES_ENREGISTREES);
    }

    @Test
    @Transactional
    void leDepot_estAnnonceCommeDouane_avantMemeQueSonTypeSoitLu() {
        // À la création, le type (discriminant alimenté par la base) n'est pas encore lu : seule la
        // classe dit qu'il s'agit d'une demande douane.
        preparerCredit();
        UtilisationDouaniere u = new UtilisationDouaniere();
        u.setStatut(StatutUtilisation.DEMANDEE);
        u.setCircuitTresor(true);
        u.setDateDemande(Instant.now());
        u.setReference("DU-TEST-" + System.nanoTime());
        u.setCertificatCredit(cert);
        u.setEntreprise(cert.getEntreprise());
        UtilisationDouaniere cree = (UtilisationDouaniere) utilisationRepository.saveAndFlush(u);
        assertThat(cree.getType()).as("type pas encore lu").isNull();

        notificationHelper.utilisationStatut(cree, "DEMANDEE", null, null);

        Long dgdId = utilisateurRepository.findByUsername("dgd").orElseThrow().getId();
        assertThat(notificationRepository.findByUtilisateurIdOrderByDateCreationDesc(dgdId).stream()
                .filter(n -> "UtilisationCredit".equals(n.getEntityType()) && cree.getId().equals(n.getEntityId()))
                .map(n -> n.getMessage()))
                .anyMatch(m -> m.contains("utilisation douane"))
                .noneMatch(m -> m.contains("TVA intérieure"));
    }

    @Test
    @Transactional
    void sansReponseDeLaDouaneEn48Heures_leSystemeValide() {
        preparerCredit();
        Instant maintenant = Instant.now();
        UtilisationDouaniere recente = douane(true, AffectationTaxe.AU_CI);
        UtilisationDouaniere echue = deposeeIlYA(49, true);
        UtilisationDouaniere ancienCircuit = deposeeIlYA(49, false);
        // Déposé avant que la règle existe : 48 heures à partir de sa mise en service, pas de son dépôt.
        UtilisationDouaniere avantLaRegle = deposeeIlYA(49, true);
        avantLaRegle.setDateLimiteValidationDgd(null);
        utilisationRepository.saveAndFlush(avantLaRegle);
        assertThat(operations.validerBulletinAutomatiquement(avantLaRegle.getId(), maintenant)).isFalse();
        assertThat(operations.ouvrirDelaisManquants()).isPositive();
        assertThat(utilisationRepository.findById(avantLaRegle.getId()).orElseThrow().getDateLimiteValidationDgd())
                .isCloseTo(maintenant.plus(48, ChronoUnit.HOURS), within(1, ChronoUnit.MINUTES));

        List<Long> aValider = utilisationRepository.findIdsBulletinsEchus(DelaiValidationDouane.ATTENTE_DOUANE,
                maintenant);
        assertThat(aValider).contains(echue.getId())
                .doesNotContain(recente.getId(), ancienCircuit.getId(), avantLaRegle.getId());

        assertThat(service.findById(recente.getId(), dgd).getDateLimiteValidationDgd())
                .as("échéance affichée : 48 heures après le dépôt")
                .isCloseTo(recente.getDateDemande().plus(48, ChronoUnit.HOURS), within(1, ChronoUnit.SECONDS));
        assertThat(operations.validerBulletinAutomatiquement(recente.getId(), maintenant)).isFalse();
        assertThat(operations.validerBulletinAutomatiquement(ancienCircuit.getId(), maintenant)).isFalse();
        assertThat(operations.validerBulletinAutomatiquement(echue.getId(), maintenant)).isTrue();
        assertThat(operations.validerBulletinAutomatiquement(echue.getId(), maintenant)).as("une seule fois").isFalse();

        UtilisationCreditDto valide = service.findById(echue.getId(), dgtcp);
        assertThat(valide.getStatut()).isEqualTo(StatutUtilisation.EN_VERIFICATION);
        assertThat(valide.getValidationDgdAutomatique()).isTrue();
        assertThat(valide.getValidationDgdPar()).isNull();
        assertThat(service.validerLiquidationTresor(echue.getId(), dgtcp).getStatut()).isEqualTo(StatutUtilisation.VISE);
    }

    @Test
    @Transactional
    void unePieceDemandeeParLaDouane_arreteLeDelai_quiRepartEntier() {
        preparerCredit();
        UtilisationDouaniere u = deposeeIlYA(47, true);
        var rejet = decisionService.saveDecision(u.getId(), DecisionCorrectionType.REJET_TEMP, "Bulletin illisible",
                Set.of("BULLETIN_LIQUIDATION"), dgd);
        assertThat(utilisationRepository.findById(u.getId()).orElseThrow().getStatut()).isEqualTo(StatutUtilisation.INCOMPLETE);
        assertThat(operations.validerBulletinAutomatiquement(u.getId(), Instant.now().plus(30, ChronoUnit.DAYS)))
                .as("pas de validation pendant l'attente de l'entreprise").isFalse();

        decisionService.resolveRejetTemp(rejet.getId(), dgd);
        UtilisationCreditDto revenue = service.findById(u.getId(), dgd);
        assertThat(revenue.getStatut()).isEqualTo(StatutUtilisation.A_RECONTROLER);
        assertThat(revenue.getDateLimiteValidationDgd()).isAfter(Instant.now().plus(47, ChronoUnit.HOURS));
        assertThat(service.validerBulletinDgd(u.getId(), null, dgd).getStatut()).isEqualTo(StatutUtilisation.EN_VERIFICATION);
    }

    @Test
    @Transactional
    void apresUnRejetDuTresor_leBulletinRepasseDevantLaDouane() {
        preparerCredit();
        UtilisationDouaniere u = douane(true, AffectationTaxe.AU_CI);
        service.validerBulletinDgd(u.getId(), null, dgd);

        var rejet = decisionService.saveDecision(u.getId(), DecisionCorrectionType.REJET_TEMP, "Facture manquante",
                Set.of("BULLETIN_LIQUIDATION"), dgtcp);
        decisionService.resolveRejetTemp(rejet.getId(), dgtcp);

        UtilisationCreditDto revenue = service.findById(u.getId(), dgd);
        assertThat(revenue.getStatut()).isEqualTo(StatutUtilisation.A_RECONTROLER);
        assertThat(revenue.getDateValidationDgd()).as("la validation est à refaire").isNull();
        assertThatThrownBy(() -> service.validerLiquidationTresor(u.getId(), dgtcp)).isInstanceOf(ApiException.class);
    }

    @Test
    @Transactional
    void lAdministrateurSuppleeLaDouane_avecUnMotif() {
        preparerCredit();
        UtilisationDouaniere u = douane(true, AffectationTaxe.AU_CI);
        assertThatThrownBy(() -> service.validerBulletinDgd(u.getId(), " ", compte("admin")))
                .isInstanceOf(ApiException.class).hasMessageContaining("motif");
        assertThat(service.validerBulletinDgd(u.getId(), "Agent absent", compte("admin")).getStatut())
                .isEqualTo(StatutUtilisation.EN_VERIFICATION);
    }

    @Test
    @Transactional
    void chacunAgitASonEtape() {
        preparerCredit();
        UtilisationDouaniere u = douane(true, AffectationTaxe.AU_CI);

        assertThatThrownBy(() -> decisionService.saveDecision(u.getId(), DecisionCorrectionType.REJET_TEMP,
                "pièce manquante", Set.of("BULLETIN_LIQUIDATION"), dgtcp))
                .as("le Trésor attend la Douane").isInstanceOf(ApiException.class).hasMessageContaining("Douane");
        assertThatThrownBy(() -> service.updateStatut(u.getId(), StatutUtilisation.REJETEE, "motif", dgtcp))
                .isInstanceOf(ApiException.class).hasMessageContaining("Douane");
        assertThatThrownBy(() -> decisionService.saveDecision(u.getId(), DecisionCorrectionType.REJET_TEMP,
                "pièce manquante", null, compte("dgi")))
                .isInstanceOf(ApiException.class).hasMessageContaining("informée");
        assertThatThrownBy(() -> service.corrigerParDgd(u.getId(), "[]", pdf(), dgd))
                .isInstanceOf(ApiException.class).hasMessageContaining("Aucune correction");
        service.validerBulletinDgd(u.getId(), null, dgd);
        assertThatThrownBy(() -> decisionService.saveDecision(u.getId(), DecisionCorrectionType.REJET_TEMP,
                "pièce manquante", null, dgd))
                .as("après sa validation, la Douane n'intervient que sur demande")
                .isInstanceOf(ApiException.class).hasMessageContaining("n'attend pas la Douane");
        assertThatThrownBy(() -> service.updateStatut(u.getId(), StatutUtilisation.REJETEE, dgd))
                .isInstanceOf(ApiException.class);
    }

    @Test
    @Transactional
    void lAncienCircuit_resteInchange() {
        preparerCredit();
        UtilisationDouaniere u = douane(false, AffectationTaxe.AU_CI);

        assertThat(service.updateStatut(u.getId(), StatutUtilisation.EN_VERIFICATION, dgd).getStatut())
                .isEqualTo(StatutUtilisation.EN_VERIFICATION);
        assertThatThrownBy(() -> service.validerLiquidationTresor(u.getId(), dgtcp))
                .isInstanceOf(ApiException.class).hasMessageContaining("ancien circuit");
        assertThatThrownBy(() -> service.demanderCorrectionDgd(u.getId(), "motif", dgtcp))
                .isInstanceOf(ApiException.class);

        UtilisationDouaniere vise = (UtilisationDouaniere) utilisationRepository.findById(u.getId()).orElseThrow();
        vise.setStatut(StatutUtilisation.VISE);
        utilisationRepository.saveAndFlush(vise);
        assertThatThrownBy(() -> service.saisirQuittances(u.getId(), QUITTANCE, null, dgtcp))
                .as("les quittances suivent l'envoi au Trésor").isInstanceOf(WorkflowTransitionException.class);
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

    /** Bulletin de 1 000 : DD 600, TVA 300, RS 100, tous proposés par l'entreprise avec {@code proposition}. */
    private UtilisationDouaniere douane(boolean circuitTresor, AffectationTaxe proposition) {
        UtilisationDouaniere u = new UtilisationDouaniere();
        u.setType(TypeUtilisation.DOUANIER);
        u.setStatut(StatutUtilisation.DEMANDEE);
        u.setCircuitTresor(circuitTresor);
        u.setDateDemande(Instant.now());
        u.setDateLimiteValidationDgd(u.getDateDemande().plus(48, ChronoUnit.HOURS));
        u.setMontant(BigDecimal.valueOf(1000));
        u.setCertificatCredit(cert);
        u.setEntreprise(cert.getEntreprise());
        u.setNumeroDeclaration("DECL-TRESOR-" + System.nanoTime());
        UtilisationDouaniere saved = (UtilisationDouaniere) utilisationRepository.saveAndFlush(u);
        ligneRepository.saveAll(List.of(
                ligne(saved, "DD", 600, proposition),
                ligne(saved, "TVA", 300, proposition),
                ligne(saved, "RS", 100, proposition)));
        return saved;
    }

    private UtilisationDouaniere deposeeIlYA(int heures, boolean circuitTresor) {
        UtilisationDouaniere u = douane(circuitTresor, AffectationTaxe.AU_CI);
        u.setDateDemande(Instant.now().minus(heures, ChronoUnit.HOURS));
        u.setDateLimiteValidationDgd(u.getDateDemande().plus(48, ChronoUnit.HOURS));
        return (UtilisationDouaniere) utilisationRepository.saveAndFlush(u);
    }

    private static LigneBulletinLiquidation ligne(UtilisationDouaniere u, String code, long valeur, AffectationTaxe aff) {
        return LigneBulletinLiquidation.builder().utilisationDouaniere(u).codeTaxe(code).denominationTaxe(code)
                .typeLigne(TypeLigneTaxe.GLOBALE).valeurTaxe(BigDecimal.valueOf(valeur)).affectationEntreprise(aff).build();
    }

    private LigneBulletinLiquidation ligne(UtilisationDouaniere u, String code) {
        return ligneRepository.findByUtilisationDouaniere_IdOrderByTypeLigneAscIdAsc(u.getId()).stream()
                .filter(l -> code.equals(l.getCodeTaxe())).findFirst().orElseThrow();
    }

    private boolean visiblePourEntreprise(UtilisationCredit u, String code) {
        return visibiliteDocumentService.visiblePour(ProcessusDocument.UTILISATION_CI_DOUANE, code,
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

    private AuthenticatedUser compte(String username) {
        var u = utilisateurRepository.findByUsername(username).orElseThrow();
        return new AuthenticatedUser(u.getId(), u.getUsername(), u.getRole());
    }
}
