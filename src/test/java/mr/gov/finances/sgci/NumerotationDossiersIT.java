package mr.gov.finances.sgci;

import mr.gov.finances.sgci.config.NumerotationDossiersMigration;
import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.DemandeCorrection;
import mr.gov.finances.sgci.domain.entity.UtilisationCredit;
import mr.gov.finances.sgci.domain.entity.UtilisationTVAInterieure;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.DemandeCorrectionRepository;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
import mr.gov.finances.sgci.repository.UtilisationCreditRepository;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.service.CertificatCreditService;
import mr.gov.finances.sgci.service.CertificatVerificationService;
import mr.gov.finances.sgci.service.NumerotationDossiersService;
import mr.gov.finances.sgci.service.VerificationPubliqueService;
import mr.gov.finances.sgci.service.archive.ImportArchiveCreditService;
import mr.gov.finances.sgci.web.dto.CreateCertificatCreditRequest;
import mr.gov.finances.sgci.web.dto.archive.ReleveArchiveDto;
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
import java.time.LocalDate;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Numérotation de l'ancienne application (Commission, décembre 2026) : le crédit prend à son ouverture
 * le numéro suivant de l'année, après l'archive ; sa demande de correction prend le même ; ses
 * utilisations déposées leur rang. La référence du dépôt reste retrouvable.
 */
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "sgci.circuit-tresor.actif=true")
class NumerotationDossiersIT {

    private static final int ANNEE = LocalDate.now(ZoneOffset.UTC).getYear();

    @Autowired private CertificatCreditService service;
    @Autowired private NumerotationDossiersService numerotation;
    @Autowired private NumerotationDossiersMigration migration;
    @Autowired private CertificatCreditRepository certificatRepository;
    @Autowired private DemandeCorrectionRepository demandeRepository;
    @Autowired private UtilisationCreditRepository utilisationRepository;
    @Autowired private UtilisateurRepository utilisateurRepository;
    @Autowired private CertificatVerificationService verificationService;
    @Autowired private VerificationPubliqueService verificationPubliqueService;
    @Autowired private ImportArchiveCreditService importArchiveService;
    @Autowired private mr.gov.finances.sgci.service.maincourante.MainCouranteService mainCourante;
    @Autowired private ApplicationContext context;

    @Test
    @Transactional
    void leTresorOuvre_leCreditSuitLArchive_etSaDemandePrendLeMemeNumero() throws Exception {
        long dernier = numerotation.dernierNumeroConnu(ANNEE);
        // Un crédit repris plus loin dans l'année : la numérotation part de lui.
        creditArchive((dernier + 5) + "/" + ANNEE);

        CertificatCredit c = enControle();
        String depotCredit = c.getReference();
        DemandeCorrection demande = c.getDemandeCorrection();
        String depotDemande = demande.getReference();
        AuthenticatedUser dgtcp = compte("dgtcp");

        assertThatThrownBy(() -> service.attribuerNumero(c.getId(), compte("dgi")))
                .as("réservé au Trésor").isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.attribuerNumero(c.getId(), dgtcp))
                .as("montants absents").isInstanceOf(ApiException.class).hasMessageContaining("montant");

        renseignerMontants(c);
        String numero = service.attribuerNumero(c.getId(), dgtcp).getReference();
        assertThat(numero).isEqualTo(String.format("%02d/%d", dernier + 6, ANNEE));
        assertThat(service.attribuerNumero(c.getId(), dgtcp).getReference()).as("idempotent").isEqualTo(numero);

        CertificatCredit numerote = certificatRepository.findById(c.getId()).orElseThrow();
        assertThat(numerote.getReferenceDepot()).isEqualTo(depotCredit);
        DemandeCorrection d = demandeRepository.findById(demande.getId()).orElseThrow();
        assertThat(d.getReference()).isEqualTo("DC " + numero);
        assertThat(d.getReferenceDepot()).isEqualTo(depotDemande);

        assertThat(service.ouvrirEtTransmettre(c.getId(), pdf(), dgtcp).getReference())
                .as("la transmission garde le numéro").isEqualTo(numero);

        // Les pièces imprimées avant portent la référence du dépôt : elle mène toujours au dossier.
        assertThat(service.getFicheByReference(depotCredit, null).getCertificat().getId()).isEqualTo(c.getId());
        assertThat(verificationService.verifyByNumero(depotCredit).isTrouve()).isTrue();
        assertThat(verificationPubliqueService.verifier(depotCredit).isTrouve()).isTrue();
    }

    @Test
    @Transactional
    void sansDemandeDeNumero_laTransmissionNumeroteLeCredit() throws Exception {
        CertificatCredit c = enControle();
        renseignerMontants(c);
        long attendu = numerotation.dernierNumeroConnu(ANNEE) + 1;
        String numero = service.ouvrirEtTransmettre(c.getId(), pdf(), compte("dgtcp")).getReference();
        assertThat(numero).isEqualTo(String.format("%02d/%d", attendu, ANNEE));
    }

    @Test
    @Transactional
    void lesUtilisationsDeposees_prennentLeurRangDansLeCredit() {
        CertificatCredit c = creditArchive("7/" + ANNEE);
        UtilisationCredit archive = utilisation(c, StatutUtilisation.CLOTUREE, "UT 4 | 4/7/" + ANNEE);
        UtilisationCredit deposee = utilisation(c, StatutUtilisation.DEMANDEE, null);
        UtilisationCredit brouillon = utilisation(c, StatutUtilisation.BROUILLON, null);

        numerotation.numeroterUtilisationsDuCredit(c);
        assertThat(utilisationRepository.findById(archive.getId()).orElseThrow().getReference())
                .as("rang du relevé").isEqualTo("UT 4/7/" + ANNEE);
        UtilisationCredit d = utilisationRepository.findById(deposee.getId()).orElseThrow();
        assertThat(d.getReference()).as("après le dernier rang").isEqualTo("UT 5/7/" + ANNEE);
        assertThat(d.getReferenceDepot()).startsWith("DU-");
        assertThat(utilisationRepository.findById(brouillon.getId()).orElseThrow().getRangCredit())
                .as("un brouillon n'a pas de rang").isNull();

        brouillon.setStatut(StatutUtilisation.DEMANDEE);
        numerotation.numeroterUtilisation(brouillon);
        assertThat(brouillon.getReference()).as("soumis").isEqualTo("UT 6/7/" + ANNEE);
        numerotation.numeroterUtilisationsDuCredit(c);
        assertThat(utilisationRepository.findById(brouillon.getId()).orElseThrow().getRangCredit())
                .as("idempotent").isEqualTo(6);
    }

    @Test
    @Transactional
    void laMigration_numeroteLExistantDansLOrdreDOuverture() {
        CertificatCredit archive = creditArchive("3/" + ANNEE);
        archive.setReference("ARCHIVE-3/" + ANNEE);
        certificatRepository.saveAndFlush(archive);

        CertificatCredit premier = creditOuvertAncien(Instant.now().minusSeconds(7200));
        CertificatCredit second = creditOuvertAncien(Instant.now().minusSeconds(3600));
        String depot = premier.getReference();

        migration.run(null);

        assertThat(certificatRepository.findById(archive.getId()).orElseThrow().getReference())
                .as("numéro d'archive sans préfixe").isEqualTo("3/" + ANNEE);
        CertificatCredit p = certificatRepository.findById(premier.getId()).orElseThrow();
        CertificatCredit s = certificatRepository.findById(second.getId()).orElseThrow();
        assertThat(NumerotationDossiersService.estNumeroCredit(p.getReference())).isTrue();
        assertThat(p.getReferenceDepot()).isEqualTo(depot);
        assertThat(rang(s.getReference())).as("ordre d'ouverture").isEqualTo(rang(p.getReference()) + 1);
        assertThat(p.getDemandeCorrection().getReference()).isEqualTo("DC " + p.getReference());

        migration.run(null);
        assertThat(certificatRepository.findById(premier.getId()).orElseThrow().getReference())
                .as("idempotente").isEqualTo(p.getReference());
    }

    @Test
    @Transactional
    void laMainCourante_retrouveLeDossierParSaReferenceDeDepot() throws Exception {
        CertificatCredit c = enControle();
        renseignerMontants(c);
        String depot = c.getReference();
        String numero = service.ouvrirEtTransmettre(c.getId(), pdf(), compte("dgtcp")).getReference();

        var lignes = mainCourante.pourMoi(compte("president"), depot).getLignes();
        assertThat(lignes).as("recherche par la référence de dépôt")
                .anySatisfy(l -> {
                    assertThat(l.getId()).isEqualTo(c.getId());
                    assertThat(l.getReference()).isEqualTo(numero);
                    assertThat(l.getReferenceDepot()).isEqualTo(depot);
                });
    }

    @Test
    @Transactional
    void unReleveDontLeNumeroEstDejaPris_estRefuse() throws Exception {
        CertificatCredit c = enControle();
        renseignerMontants(c);
        String numero = service.attribuerNumero(c.getId(), compte("dgtcp")).getReference();

        ReleveArchiveDto releve = new ReleveArchiveDto();
        releve.setNumeroCredit(numero);
        assertThatThrownBy(() -> importArchiveService.refuserSiDejaRepris(releve))
                .isInstanceOf(ApiException.class).hasMessageContaining("déjà celui d'un crédit ouvert");
    }

    // ── fixtures ───────────────────────────────────────────────────────────────────────────────

    private CertificatCredit enControle() {
        DemandeAdopteeDeTest.Ids depot = DemandeAdopteeDeTest.creer(context);
        var cree = service.create(CreateCertificatCreditRequest.builder().entrepriseId(depot.entrepriseId())
                .demandeCorrectionId(depot.demandeId()).build());
        service.prendreEnCharge(cree.getId(), compte("dgtcp"));
        return certificatRepository.findById(cree.getId()).orElseThrow();
    }

    /** Crédit de l'ancien circuit déjà ouvert, avec sa demande, avant la nouvelle numérotation. */
    private CertificatCredit creditOuvertAncien(Instant ouverture) {
        CertificatCredit c = enControle();
        c.setStatut(StatutCertificat.OUVERT);
        c.setCircuitTresor(false);
        c.setDateMiseEnPlace(ouverture);
        return certificatRepository.saveAndFlush(c);
    }

    private CertificatCredit creditArchive(String numeroCredit) {
        CertificatCredit modele = enControle();
        CertificatCredit c = new CertificatCredit();
        c.setNumero(ImportArchiveCreditService.PREFIXE_NUMERO + numeroCredit);
        c.setReference(numeroCredit);
        c.setEntreprise(modele.getEntreprise());
        c.setStatut(StatutCertificat.OUVERT);
        c.setDateEmission(Instant.now());
        return certificatRepository.saveAndFlush(c);
    }

    private UtilisationCredit utilisation(CertificatCredit c, StatutUtilisation statut, String libelleArchive) {
        UtilisationTVAInterieure u = new UtilisationTVAInterieure();
        u.setCertificatCredit(c);
        u.setEntreprise(c.getEntreprise());
        u.setStatut(statut);
        u.setReference("DU-TEST-" + Long.toString(System.nanoTime(), 36).toUpperCase());
        u.setDateDemande(Instant.now());
        u.setMontant(BigDecimal.TEN);
        u.setMontantTVA(BigDecimal.TEN);
        u.setOrigineArchiveLibelle(libelleArchive);
        return utilisationRepository.saveAndFlush(u);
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

    private static int rang(String numeroCredit) {
        return Integer.parseInt(numeroCredit.substring(0, numeroCredit.indexOf('/')));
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
