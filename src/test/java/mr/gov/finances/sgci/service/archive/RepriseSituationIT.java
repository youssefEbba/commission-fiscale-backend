package mr.gov.finances.sgci.service.archive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.support.TransactionTemplate;

import mr.gov.finances.sgci.domain.entity.AutoriteContractante;
import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.Convention;
import mr.gov.finances.sgci.domain.entity.Entreprise;
import mr.gov.finances.sgci.domain.entity.Marche;
import mr.gov.finances.sgci.domain.entity.UtilisationTVAInterieure;
import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.domain.enums.StatutMarche;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;
import mr.gov.finances.sgci.domain.enums.TypeUtilisation;
import mr.gov.finances.sgci.repository.AutoriteContractanteRepository;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.ConventionRepository;
import mr.gov.finances.sgci.repository.EntrepriseRepository;
import mr.gov.finances.sgci.repository.MarcheRepository;
import mr.gov.finances.sgci.repository.UtilisationCreditRepository;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.service.CertificatCreditService;
import mr.gov.finances.sgci.service.EntrepriseService;
import mr.gov.finances.sgci.service.RattachementsManquants;
import mr.gov.finances.sgci.service.UtilisationCreditEligibilityHelper;
import mr.gov.finances.sgci.web.dto.EntrepriseDto;
import mr.gov.finances.sgci.web.dto.archive.ArchiveCreditAdminDtos.CompletionRequest;
import mr.gov.finances.sgci.web.dto.archive.ArchiveCreditAdminDtos.CreditARattacherDto;
import mr.gov.finances.sgci.web.dto.archive.LotArchiveDtos.LigneRepriseDto;
import mr.gov.finances.sgci.web.dto.archive.LotArchiveDtos.RepriseResultatDto;
import mr.gov.finances.sgci.web.exception.ApiException;

/**
 * Reprise d'une situation de l'ancienne application en une seule action (27/12/2026) : les crédits
 * entrent même sans entreprise, autorité, convention ni marché ; les entités se rattachent ensuite ;
 * un fichier plus récent complète les crédits sans rien doubler.
 */
@SpringBootTest
@ActiveProfiles("test")
class RepriseSituationIT {

    private static final AuthenticatedUser ADMIN = new AuthenticatedUser(1L, "admin", Role.ADMIN_SI);

    @Autowired private ImportArchiveLotService service;
    @Autowired private RattachementArchiveService rattachement;
    @Autowired private EntrepriseService entrepriseService;
    @Autowired private CertificatCreditService certificatService;
    @Autowired private UtilisationCreditEligibilityHelper eligibilite;
    @Autowired private EntrepriseRepository entreprises;
    @Autowired private AutoriteContractanteRepository autorites;
    @Autowired private ConventionRepository conventions;
    @Autowired private MarcheRepository marches;
    @Autowired private CertificatCreditRepository certificats;
    @Autowired private UtilisationCreditRepository utilisations;
    @Autowired private TransactionTemplate tx;
    @MockitoBean private DgiNifClient dgi;

    private String n;

    @BeforeEach
    void setUp() {
        n = String.valueOf(System.nanoTime() % 1_000_000_000L);
    }

    @Test
    void unCreditInconnuEstReprisPuisRattacheAuNifDeSonEntreprise() {
        RepriseResultatDto bilan = service.reprendre(fichier("inconnu", bloc("88" + n, "A" + n + "/2026")), false, ADMIN);

        assertThat(bilan.getCrees()).isEqualTo(1);
        assertThat(bilan.getErreurs()).isZero();
        assertThat(bilan.getEcartsDeSolde()).isZero();
        LigneRepriseDto ligne = bilan.getCredits().get(0);
        assertThat(ligne.getEntitesManquantes()).containsExactly("ENTREPRISE", "AUTORITE", "CONVENTION", "MARCHE");
        assertThat(ligne.getSoldesConformes()).isTrue();
        Long id = ligne.getCertificatId();

        // Il se consulte, mais aucune utilisation ne s'y dépose sans entreprise.
        assertThat(certificatService.findById(id, ADMIN).getEntitesManquantes()).contains("ENTREPRISE");
        assertThat(certificatService.findById(id, ADMIN).getNifArchive()).isEqualTo("88" + n);
        assertThatThrownBy(() -> tx.executeWithoutResult(t -> eligibilite.assertCertificatEligible(
                certificats.findById(id).orElseThrow(), TypeUtilisation.TVA_INTERIEURE)))
                .isInstanceOf(ApiException.class).hasMessageContaining("entreprise titulaire n'est pas encore rattachée");

        // L'entreprise est enregistrée avec ce NIF, écrit avec des zéros de tête : elle reçoit son crédit.
        EntrepriseDto creee = entrepriseService.create(EntrepriseDto.builder()
                .raisonSociale("Inscrite après la reprise " + n).nif("0088" + n).build());
        tx.executeWithoutResult(t -> {
            CertificatCredit c = certificats.findById(id).orElseThrow();
            assertThat(c.getEntreprise().getId()).isEqualTo(creee.getId());
            assertThat(c.getDemandeCorrection().getEntreprise().getId()).isEqualTo(creee.getId());
            assertThat(utilisations.findByCertificatCreditId(id)).isNotEmpty()
                    .allSatisfy(u -> assertThat(u.getEntreprise().getId()).isEqualTo(creee.getId()));
            eligibilite.assertCertificatEligible(c, TypeUtilisation.TVA_INTERIEURE);
        });
    }

    @Test
    void lesAutresEntitesSeRattachentUneParUne() {
        Long id = service.reprendre(fichier("partiel", bloc("89" + n, "B" + n + "/2026")), false, ADMIN)
                .getCredits().get(0).getCertificatId();
        AutoriteContractante ac = autorites.save(AutoriteContractante.builder().nom("Autorité " + n).code("Z" + n).build());
        Convention conv = conventions.save(Convention.builder()
                .reference("CONV-R-" + n).intitule("Convention " + n).autoriteContractante(ac).build());
        Marche marche = marches.save(Marche.builder().numeroMarche("M-" + n).montantContratHt(BigDecimal.TEN).statut(StatutMarche.EN_COURS)
                .autoriteContractante(ac).convention(conv).build());
        Entreprise autre = entreprises.save(Entreprise.builder().raisonSociale("Autre " + n).nif("90" + n).build());

        // Le marché apporte son autorité et sa convention.
        CreditARattacherDto dto = rattachement.completer(id, CompletionRequest.builder().marcheId(marche.getId()).build());
        assertThat(dto.getManquants()).containsExactly("ENTREPRISE");
        assertThat(dto.getAutoriteContractanteId()).isEqualTo(ac.getId());
        assertThat(dto.getConventionId()).isEqualTo(conv.getId());

        // Une entreprise d'un autre NIF demande une confirmation.
        assertThatThrownBy(() -> rattachement.completer(id, CompletionRequest.builder().entrepriseId(autre.getId()).build()))
                .isInstanceOf(ApiException.class).hasMessageContaining("n'est pas celui du crédit");
        dto = rattachement.completer(id, CompletionRequest.builder().entrepriseId(autre.getId())
                .confirmerNifDifferent(true).build());
        assertThat(dto.getManquants()).isEmpty();
        assertThat(rattachement.aRattacher()).noneMatch(c -> c.getCertificatId().equals(id));

        // Compléter ne corrige pas : changer d'entreprise reste à l'administrateur.
        Entreprise tierce = entreprises.save(Entreprise.builder().raisonSociale("Tierce " + n).nif("91" + n).build());
        assertThatThrownBy(() -> rattachement.completer(id, CompletionRequest.builder().entrepriseId(tierce.getId()).build()))
                .isInstanceOf(ApiException.class).hasMessageContaining("déjà rattaché");
    }

    @Test
    void unFichierPlusRecentCompleteLeCreditEtLeMemeFichierNeChangeRien() {
        String numero = "C" + n + "/2026";
        ExportPeriodeFixture.Bloc octobre = bloc("92" + n, numero);
        MockMultipartFile premier = fichier("octobre", octobre);
        Long id = service.reprendre(premier, false, ADMIN).getCredits().get(0).getCertificatId();

        RepriseResultatDto encore = service.reprendre(premier, false, ADMIN);
        assertThat(encore.getInchanges()).isEqualTo(1);
        assertThat(utilisations.findByCertificatCreditId(id)).hasSize(2);

        // Export de fin d'année : une utilisation intérieure de plus (30 379,73).
        RepriseResultatDto decembre = service.reprendre(fichier("decembre", decembre(octobre, numero)), false, ADMIN);
        LigneRepriseDto ligne = decembre.getCredits().get(0);
        assertThat(decembre.getCompletes()).isEqualTo(1);
        assertThat(ligne.getCertificatId()).isEqualTo(id);
        assertThat(ligne.getUtilisationsAjoutees()).isEqualTo(1);
        assertThat(ligne.getSoldesConformes()).isTrue();
        assertThat(utilisations.findByCertificatCreditId(id)).hasSize(3);
        assertThat(certificats.findById(id).orElseThrow().getSoldeTVA()).isEqualByComparingTo("2400000.00");
    }

    /** 1 000 consommés ici, puis 30 379,73 ajoutés par le fichier : les deux sont déduits. */
    @Test
    void unCreditDejaUtiliseDansLApplicationGardeSesUtilisationsEtRecoitCellesDuFichier() {
        String numero = "D" + n + "/2026";
        ExportPeriodeFixture.Bloc octobre = bloc("93" + n, numero);
        Long id = service.reprendre(fichier("avant", octobre), false, ADMIN).getCredits().get(0).getCertificatId();
        utiliserDansLApplication(id, "1000", "2429379.73");

        RepriseResultatDto bilan = service.reprendre(fichier("apres", decembre(octobre, numero)), false, ADMIN);

        assertThat(bilan.getErreurs()).isZero();
        assertThat(bilan.getCompletes()).isEqualTo(1);
        assertThat(utilisations.findByCertificatCreditId(id)).hasSize(4);
        assertThat(certificats.findById(id).orElseThrow().getSoldeTVA()).isEqualByComparingTo("2399000.00");
        // Redéposer le même fichier ne déduit pas une seconde fois.
        service.reprendre(fichier("encore", decembre(octobre, numero)), false, ADMIN);
        assertThat(certificats.findById(id).orElseThrow().getSoldeTVA()).isEqualByComparingTo("2399000.00");
    }

    @Test
    void uneOperationPeutEtreDejaSaisieOuUnSoldeInsuffisantArretentLeCredit() {
        String numero = "F" + n + "/2026";
        ExportPeriodeFixture.Bloc octobre = bloc("97" + n, numero);
        Long id = service.reprendre(fichier("double", octobre), false, ADMIN).getCredits().get(0).getCertificatId();
        utiliserDansLApplication(id, "30379.73", "2400000.00");
        RepriseResultatDto bilan = service.reprendre(fichier("double2", decembre(octobre, numero)), false, ADMIN);
        assertThat(bilan.getErreurs()).isEqualTo(1);
        assertThat(bilan.getCredits().get(0).getMessage()).contains("peut-être la même");

        String autre = "G" + n + "/2026";
        ExportPeriodeFixture.Bloc b = bloc("98" + n, autre);
        Long vide = service.reprendre(fichier("vide", b), false, ADMIN).getCredits().get(0).getCertificatId();
        utiliserDansLApplication(vide, "2430000", "379.73");
        bilan = service.reprendre(fichier("vide2", decembre(b, autre)), false, ADMIN);
        assertThat(bilan.getErreurs()).isEqualTo(1);
        assertThat(bilan.getCredits().get(0).getMessage()).contains("ne les couvre pas");
        assertThat(utilisations.findByCertificatCreditId(vide)).hasSize(3);
        assertThat(certificats.findById(vide).orElseThrow().getSoldeTVA()).isEqualByComparingTo("379.73");
    }

    private void utiliserDansLApplication(Long certificatId, String montant, String soldeApres) {
        tx.executeWithoutResult(t -> {
            CertificatCredit c = certificats.findById(certificatId).orElseThrow();
            UtilisationTVAInterieure u = new UtilisationTVAInterieure();
            u.setCertificatCredit(c);
            u.setStatut(StatutUtilisation.LIQUIDEE);
            u.setMontant(new BigDecimal(montant));
            utilisations.save(u);
            c.setSoldeTVA(new BigDecimal(soldeApres));
        });
    }

    @Test
    void leNumeroDUnCreditOuvertDansLApplicationNeBloquePasUneAutreEntreprise() {
        String numero = "777/" + n.substring(0, 4);
        Entreprise titulaire = entreprises.save(Entreprise.builder().raisonSociale("Ouvert ici " + n).nif("94" + n).build());
        CertificatCredit natif = new CertificatCredit();
        natif.setNumero("CERT-" + n);
        natif.setReference(numero);
        natif.setEntreprise(titulaire);
        natif.setStatut(mr.gov.finances.sgci.domain.enums.StatutCertificat.OUVERT);
        certificats.save(natif);

        RepriseResultatDto meme = service.reprendre(fichier("meme", bloc("94" + n, numero)), false, ADMIN);
        assertThat(meme.getErreurs()).isEqualTo(1);
        assertThat(meme.getCredits().get(0).getMessage()).contains("même entreprise");

        RepriseResultatDto autre = service.reprendre(fichier("autre", bloc("95" + n, numero)), false, ADMIN);
        assertThat(autre.getCrees()).isEqualTo(1);
        assertThat(autre.getCredits().get(0).getReference()).isEqualTo("ARCHIVE-" + numero);
    }

    @Test
    void lAutoriteEstReconnueAuSigleDesMarchesDejaRattaches() {
        String sigle = "SIG" + n;
        AutoriteContractante ac = autorites.save(AutoriteContractante.builder().nom("Ministère " + n).build());
        for (int i = 0; i < 2; i++) {
            marches.save(Marche.builder().numeroMarche("10" + i + "/T/00" + i + "/CPMP/" + sigle + "/2025")
                    .montantContratHt(BigDecimal.TEN).statut(StatutMarche.EN_COURS).autoriteContractante(ac).build());
        }
        ExportPeriodeFixture.Bloc b = ExportPeriodeFixture.avecTransfert("96" + n, "E" + n + "/2026",
                "4567/T/089/CPMP/" + sigle + "/2026 DU 03/09/2026");
        Long id = service.reprendre(fichier("sigle", b), false, ADMIN).getCredits().get(0).getCertificatId();

        tx.executeWithoutResult(t -> assertThat(certificats.findById(id).orElseThrow()
                .getDemandeCorrection().getAutoriteContractante().getId()).isEqualTo(ac.getId()));
        assertThat(tx.<List<String>>execute(t -> RattachementsManquants.de(certificats.findById(id).orElseThrow())))
                .contains("ENTREPRISE").doesNotContain("AUTORITE");
    }

    // ── fixtures ──

    private ExportPeriodeFixture.Bloc bloc(String nif, String numero) {
        return ExportPeriodeFixture.avecTransfert(nif, numero, "9" + n + "/T/038/QQ" + n + "/WW" + n + "/2026 DU 03/09/2026");
    }

    /** Le même crédit, avec une utilisation intérieure de plus. */
    private static ExportPeriodeFixture.Bloc decembre(ExportPeriodeFixture.Bloc b, String numero) {
        List<ExportPeriodeFixture.Utilisation> lignes = new ArrayList<>(b.utilisations());
        lignes.add(new ExportPeriodeFixture.Utilisation("20/12/2026", "UT 3 | 3/" + numero, "30379.73", ""));
        return new ExportPeriodeFixture.Bloc(b.nif(), b.referenceMarche(), b.duree(), b.dateCredit(), b.numeroCredit(),
                b.montantMarche(), b.montantCredit(), b.transfert(), b.creditDouanier(), b.creditInterieur(),
                b.soldeDouanier(), "2.400.000,00", b.ligneTransfert(), lignes, b.totaux());
    }

    private MockMultipartFile fichier(String nom, ExportPeriodeFixture.Bloc... blocs) {
        ExportPeriodeFixture f = new ExportPeriodeFixture();
        for (ExportPeriodeFixture.Bloc b : blocs) {
            f = f.bloc(b);
        }
        return f.fichier(nom + "_" + n + ".xls");
    }
}
