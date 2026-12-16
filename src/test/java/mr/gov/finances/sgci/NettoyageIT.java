package mr.gov.finances.sgci;

import mr.gov.finances.sgci.config.PermissionsObsoletesMigration;
import mr.gov.finances.sgci.domain.entity.Avenant;
import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.ClotureCredit;
import mr.gov.finances.sgci.domain.entity.Marche;
import mr.gov.finances.sgci.domain.entity.Permission;
import mr.gov.finances.sgci.domain.entity.RolePermission;
import mr.gov.finances.sgci.domain.entity.Utilisateur;
import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.domain.enums.StatutAvenant;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;
import mr.gov.finances.sgci.domain.enums.StatutMarche;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;
import mr.gov.finances.sgci.domain.enums.TypeAvenant;
import mr.gov.finances.sgci.domain.enums.TypeOperationCloture;
import mr.gov.finances.sgci.repository.AvenantRepository;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.ClotureCreditRepository;
import mr.gov.finances.sgci.repository.MarcheRepository;
import mr.gov.finances.sgci.repository.PermissionRepository;
import mr.gov.finances.sgci.repository.RolePermissionRepository;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
import mr.gov.finances.sgci.repository.UtilisationCreditRepository;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.service.AvenantService;
import mr.gov.finances.sgci.service.CertificatCreditService;
import mr.gov.finances.sgci.service.ClotureCreditService;
import mr.gov.finances.sgci.service.CommissionRelaisService;
import mr.gov.finances.sgci.web.dto.CreateCertificatCreditRequest;
import mr.gov.finances.sgci.web.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Lot « nettoyage » : statuts du marché enfin posés, droits sans effet supprimés, droits de la
 * commission relais respectés, voie de la lettre de correction retirée.
 */
@SpringBootTest
@ActiveProfiles("test")
class NettoyageIT {

    private static final String DEMO_CERTIFICAT = "CI-DEMO-SCEN-E";

    @Autowired private AvenantService avenantService;
    @Autowired private ClotureCreditService clotureCreditService;
    @Autowired private CommissionRelaisService commissionRelaisService;
    @Autowired private CertificatCreditService certificatCreditService;
    @Autowired private PermissionsObsoletesMigration migration;
    @Autowired private AvenantRepository avenantRepository;
    @Autowired private CertificatCreditRepository certificatRepository;
    @Autowired private ClotureCreditRepository clotureCreditRepository;
    @Autowired private MarcheRepository marcheRepository;
    @Autowired private PermissionRepository permissionRepository;
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private UtilisateurRepository utilisateurRepository;
    @Autowired private UtilisationCreditRepository utilisationRepository;

    // ── statut du marché ───────────────────────────────────────────────────────────────────────

    @Test
    @Transactional
    void lApplicationDUnAvenantPasseLeMarcheAAvenant() {
        CertificatCredit c = certificatOuvert();
        Marche m = marcheEnCours(c);
        Avenant a = avenantRepository.saveAndFlush(Avenant.builder()
                .numero("AV-NET-" + System.nanoTime())
                .type(TypeAvenant.JURIDIQUE)
                .statut(StatutAvenant.ADOPTE)
                .motif("Avenant adopté")
                .dateDepot(Instant.now())
                .certificatCredit(c)
                .build());

        avenantService.appliquer(a.getId(), null, compte("dgtcp"));

        assertThat(marcheRepository.findById(m.getId()).orElseThrow().getStatut()).isEqualTo(StatutMarche.AVENANT);
    }

    @Test
    @Transactional
    void laClotureDuDernierCreditClotureLeMarche() {
        CertificatCredit c = certificatOuvert();
        Marche m = marcheEnCours(c);
        ClotureCredit cc = clotureCreditRepository.findByCertificatCreditId(c.getId())
                .orElseGet(() -> ClotureCredit.builder().certificatCredit(c).reference("CL-NET").build());
        cc.setTypeOperation(TypeOperationCloture.CLOTURE);
        cc.setDateProposition(Instant.now());
        cc.setApprouvee(true);
        cc.setDateCloture(null);
        cc = clotureCreditRepository.saveAndFlush(cc);

        clotureCreditService.finaliserParDgtcp(cc.getId(), compte("dgtcp"));

        assertThat(certificatRepository.findById(c.getId()).orElseThrow().getStatut()).isEqualTo(StatutCertificat.CLOTURE);
        assertThat(marcheRepository.findById(m.getId()).orElseThrow().getStatut()).isEqualTo(StatutMarche.CLOTURE);
    }

    // ── droits sans effet ──────────────────────────────────────────────────────────────────────

    @Test
    void leSeedNeCreePlusLesDroitsSansEffet() {
        for (String code : PermissionsObsoletesMigration.CODES_OBSOLETES) {
            assertThat(permissionRepository.findByCode(code)).as(code).isEmpty();
        }
    }

    @Test
    @Transactional
    void laMigrationSupprimeLesDroitsSansEffetEtLeursLiaisons() {
        Permission p = permissionRepository.saveAndFlush(Permission.builder()
                .code("cloture.report.view").description("Ancien droit").build());
        rolePermissionRepository.saveAndFlush(RolePermission.builder().role(Role.DGTCP).permission(p).build());

        migration.run(null);
        rolePermissionRepository.flush();

        assertThat(permissionRepository.findByCode("cloture.report.view")).isEmpty();
        assertThat(rolePermissionRepository.findByRole(Role.DGTCP))
                .noneMatch(rp -> "cloture.report.view".equals(rp.getPermission().getCode()));
    }

    // ── commission relais ──────────────────────────────────────────────────────────────────────

    @Test
    @Transactional
    void retirerUnDroitALaCommissionRelaisLeCoupeVraiment() {
        AuthenticatedUser relais = compte("commission_relais");
        assertThat(commissionRelaisService.listEntreprises(relais, PageRequest.of(0, 5), null)).isNotNull();

        Permission liste = permissionRepository.findByCode("commission.relais.list.entreprises").orElseThrow();
        rolePermissionRepository.deleteByRoleAndPermission(Role.COMMISSION_RELAIS, liste);
        rolePermissionRepository.flush();

        assertThatThrownBy(() -> commissionRelaisService.listEntreprises(relais, PageRequest.of(0, 5), null))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("commission.relais.list.entreprises");
        // Quitter l'impersonation ne dépend d'aucun droit.
        assertThat(commissionRelaisService.release(relais).getToken()).isNotBlank();
    }

    // ── voie de la lettre de correction ────────────────────────────────────────────────────────

    @Test
    @Transactional
    void laMiseEnPlaceExigeLaDemandeDeCorrection() {
        Long entrepriseId = utilisateurRepository.findByUsername("entreprise").orElseThrow().getEntreprise().getId();
        assertThatThrownBy(() -> certificatCreditService.create(CreateCertificatCreditRequest.builder()
                .entrepriseId(entrepriseId).brouillon(false).build()))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("demande de correction est obligatoire");
    }

    // ── outils ─────────────────────────────────────────────────────────────────────────────────

    private CertificatCredit certificatOuvert() {
        CertificatCredit c = certificatRepository.findByNumero(DEMO_CERTIFICAT).orElseThrow();
        utilisationRepository.findByCertificatCreditId(c.getId()).forEach(u -> {
            u.setStatut(StatutUtilisation.LIQUIDEE);
            utilisationRepository.save(u);
        });
        c.setStatut(StatutCertificat.OUVERT);
        c.setTransfertCredit(null);
        return certificatRepository.saveAndFlush(c);
    }

    private Marche marcheEnCours(CertificatCredit c) {
        assertThat(c.getDemandeCorrection()).as("demande du crédit de démonstration").isNotNull();
        Marche m = c.getDemandeCorrection().getMarche();
        assertThat(m).as("marché du crédit de démonstration").isNotNull();
        m.setStatut(StatutMarche.EN_COURS);
        return marcheRepository.saveAndFlush(m);
    }

    private AuthenticatedUser compte(String username) {
        Utilisateur u = utilisateurRepository.findByUsername(username).orElseThrow();
        return new AuthenticatedUser(u.getId(), u.getUsername(), u.getRole());
    }
}
