package mr.gov.finances.sgci;

import mr.gov.finances.sgci.config.PermissionsRevoqueesMigration;
import mr.gov.finances.sgci.domain.entity.Permission;
import mr.gov.finances.sgci.domain.entity.RolePermission;
import mr.gov.finances.sgci.domain.entity.Utilisateur;
import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.PermissionRepository;
import mr.gov.finances.sgci.repository.RolePermissionRepository;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.service.CertificatCreditService;
import mr.gov.finances.sgci.service.PermissionService;
import mr.gov.finances.sgci.web.dto.CreateCertificatCreditRequest;
import mr.gov.finances.sgci.web.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * La demande de mise en place appartient à l'autorité contractante : l'entreprise ne la dépose pas
 * et, depuis le 16 décembre 2026, ne l'annule plus non plus.
 */
@SpringBootTest
@ActiveProfiles("test")
class AnnulationMiseEnPlaceIT {

    private static final String ANNULER = "mise_en_place.annuler";

    @Autowired private PermissionService permissionService;
    @Autowired private PermissionRepository permissionRepository;
    @Autowired private RolePermissionRepository rolePermissionRepository;
    @Autowired private PermissionsRevoqueesMigration migration;
    @Autowired private CertificatCreditService service;
    @Autowired private CertificatCreditRepository certificatRepository;
    @Autowired private UtilisateurRepository utilisateurRepository;
    @Autowired private ApplicationContext context;

    @Test
    void lEntrepriseNaPlusLeDroitDAnnuler_lesAutresLeGardent() {
        assertThat(permissionService.findPermissionCodesByRole(Role.ENTREPRISE)).doesNotContain(ANNULER);
        assertThat(permissionService.findPermissionCodesByRole(Role.PRESIDENT)).contains(ANNULER);
        assertThat(permissionService.findPermissionCodesByRole(Role.AUTORITE_UEP)).contains(ANNULER);
    }

    @Test
    @Transactional
    void unDroitReaccordeEstRepris_auDemarrageSuivant() {
        // Une base déjà en service garde la liaison accordée par l'ancien seed : la migration la retire.
        Permission annuler = permissionRepository.findByCode(ANNULER).orElseThrow();
        rolePermissionRepository.save(RolePermission.builder().role(Role.ENTREPRISE).permission(annuler).build());
        assertThat(rolePermissionRepository.findByRoleAndPermission(Role.ENTREPRISE, annuler)).isPresent();

        migration.run(null);

        assertThat(rolePermissionRepository.findByRoleAndPermission(Role.ENTREPRISE, annuler)).isEmpty();
    }

    @Test
    @Transactional
    void leTitulaireNePeutPasAnnulerLaDemande() {
        DemandeAdopteeDeTest.Ids depot = DemandeAdopteeDeTest.creer(context);
        var depose = service.create(CreateCertificatCreditRequest.builder().entrepriseId(depot.entrepriseId())
                .demandeCorrectionId(depot.demandeId()).build());
        Utilisateur titulaire = utilisateurRepository.findAll().stream()
                .filter(u -> u.getRole() == Role.ENTREPRISE && u.getEntreprise() != null
                        && depot.entrepriseId().equals(u.getEntreprise().getId()))
                .findFirst().orElseThrow();

        assertThatThrownBy(() -> service.updateStatut(depose.getId(), StatutCertificat.ANNULE,
                new AuthenticatedUser(titulaire.getId(), titulaire.getUsername(), titulaire.getRole())))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("non autorisé à annuler");
        assertThat(certificatRepository.findById(depose.getId()).orElseThrow().getStatut())
                .isNotEqualTo(StatutCertificat.ANNULE);
    }
}
