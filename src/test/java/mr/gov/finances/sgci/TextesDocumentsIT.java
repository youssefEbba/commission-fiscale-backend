package mr.gov.finances.sgci;

import mr.gov.finances.sgci.domain.entity.AuditLog;
import mr.gov.finances.sgci.domain.entity.Utilisateur;
import mr.gov.finances.sgci.domain.enums.AuditAction;
import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.repository.AuditLogRepository;
import mr.gov.finances.sgci.repository.TexteDocumentRepository;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.service.PermissionService;
import mr.gov.finances.sgci.service.TexteDocumentService;
import mr.gov.finances.sgci.web.controller.TexteDocumentController;
import mr.gov.finances.sgci.web.dto.TexteDocumentDto;
import mr.gov.finances.sgci.web.exception.ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Les textes des documents de sortie : la Commission réécrit un titre ou une phrase de la lettre
 * d'adoption, du certificat ou des certificats d'utilisation, et peut revenir au texte d'origine.
 *
 * <p>Niveau service : Tomcat ne démarre pas sur ce poste.
 */
@SpringBootTest
@ActiveProfiles("test")
class TextesDocumentsIT {

    private static final String CLE = "adoption.decision";

    @Autowired
    private TexteDocumentController controller;

    @Autowired
    private TexteDocumentRepository repository;

    @Autowired
    private AuditLogRepository auditLogRepository;

    @Autowired
    private PermissionService permissionService;

    @Autowired
    private UtilisateurRepository utilisateurRepository;

    @AfterEach
    void nettoyer() {
        repository.findByCle(CLE).ifPresent(repository::delete);
        SecurityContextHolder.clearContext();
    }

    @Test
    void sansModificationLaListeEstVideEtLEcranGardeSesTextes() {
        // Mise en service sans effet sur les documents : aucune ligne, donc le texte d'origine.
        authentifier("president", Role.PRESIDENT);
        assertThat(controller.lireModifies()).noneMatch(t -> t.getCle().equals(CLE));
    }

    @Test
    void lePresidentReecritUnTextePuisRetablitLOrigine() {
        authentifier("president", Role.PRESIDENT);
        String texte = "La Commission Fiscale a adopté la demande {reference} déposée par {entreprise}.";

        TexteDocumentDto modifie = controller.modifier(CLE, requete(texte));

        assertThat(modifie.getValeur()).isEqualTo(texte);
        assertThat(modifie.getModifiePar()).isEqualTo("president");
        assertThat(modifie.getDateModification()).isNotNull();
        assertThat(controller.lireModifies()).anySatisfy(t -> {
            assertThat(t.getCle()).isEqualTo(CLE);
            assertThat(t.getValeur()).isEqualTo(texte);
        });

        // Une seconde modification remplace la première, sans doublon.
        controller.modifier(CLE, requete("Deuxième version."));
        assertThat(repository.findAll()).filteredOn(t -> t.getCle().equals(CLE)).hasSize(1);

        controller.retablir(CLE);
        assertThat(repository.existsByCle(CLE)).isFalse();
        assertThat(controller.lireModifies()).noneMatch(t -> t.getCle().equals(CLE));
    }

    @Test
    void chaqueGesteLaisseUneTraceAvecLeTexteRetire() {
        authentifier("admin", Role.ADMIN_SI);
        controller.modifier(CLE, requete("Texte de la Commission."));
        controller.retablir(CLE);

        List<AuditLog> traces = auditLogRepository.findAll().stream()
                .filter(a -> "TexteDocument".equals(a.getEntityType()) && CLE.equals(a.getEntityId()))
                .toList();
        assertThat(traces).extracting(AuditLog::getAction).contains(AuditAction.UPDATE, AuditAction.DELETE);
        // La remise à zéro garde le texte effacé : on sait ce que disaient les documents produits avant.
        assertThat(traces).filteredOn(a -> a.getAction() == AuditAction.DELETE)
                .anySatisfy(a -> assertThat(String.valueOf(a.getObjectSnapshot())).contains("Texte de la Commission."));
    }

    @Test
    void retablirUnTexteJamaisModifieNeFaitRien() {
        authentifier("admin", Role.ADMIN_SI);
        long avant = repository.count();
        controller.retablir("certificat.titre");
        assertThat(repository.count()).isEqualTo(avant);
    }

    @Test
    void unTexteVideEstRefuse() {
        authentifier("admin", Role.ADMIN_SI);
        assertThatThrownBy(() -> controller.modifier(CLE, requete("   ")))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Rétablir");
        assertThat(repository.existsByCle(CLE)).isFalse();
    }

    @Test
    void uneCleInconnueEstRefuseeEtNonCreee() {
        authentifier("admin", Role.ADMIN_SI);
        long avant = repository.count();

        assertThatThrownBy(() -> controller.modifier("adoption.texte_libre", requete("n'importe quoi")))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("référentiel fermé");
        assertThatThrownBy(() -> controller.retablir("adoption.texte_libre"))
                .isInstanceOf(ApiException.class);

        assertThat(repository.count()).isEqualTo(avant);
    }

    @Test
    void leReferentielCouvreLesQuatreDocumentsEtLEnTete() {
        assertThat(TexteDocumentService.CLES).hasSize(36);
        assertThat(TexteDocumentService.CLES).allSatisfy(cle -> assertThat(cle).matches(
                "(entete|adoption|certificat|utilisation_douane|utilisation_tva)\\.[a-z_]+"));
    }

    // ── l'habilitation ─────────────────────────────────────────────────────────────────────────

    @Test
    void administrateurEtPresidentOntLeDroit() {
        assertThat(permissionService.findPermissionCodesByRole(Role.ADMIN_SI)).contains("document.textes.manage");
        assertThat(permissionService.findPermissionCodesByRole(Role.PRESIDENT)).contains("document.textes.manage");
    }

    @Test
    void lesAutresRolesLisentMaisNeModifientPas() {
        for (Role role : List.of(Role.DGTCP, Role.ENTREPRISE, Role.AUTORITE_CONTRACTANTE)) {
            assertThat(permissionService.findPermissionCodesByRole(role)).doesNotContain("document.textes.manage");
        }
        // Le Trésor produit les certificats d'utilisation : il lit les textes en vigueur.
        authentifier("dgtcp", Role.DGTCP);
        assertThat(controller.lireModifies()).isNotNull();
        assertThatThrownBy(() -> controller.modifier(CLE, requete("Texte pirate")))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> controller.retablir(CLE))
                .isInstanceOf(AccessDeniedException.class);
    }

    // ── utilitaires ────────────────────────────────────────────────────────────────────────────

    private TexteDocumentController.ModifierTexteRequest requete(String valeur) {
        TexteDocumentController.ModifierTexteRequest r = new TexteDocumentController.ModifierTexteRequest();
        r.setValeur(valeur);
        return r;
    }

    private void authentifier(String username, Role role) {
        Utilisateur u = utilisateurRepository.findByUsername(username).orElseThrow();
        AuthenticatedUser principal = new AuthenticatedUser(u.getId(), u.getUsername(), role);
        Collection<SimpleGrantedAuthority> authorities = new ArrayList<>();
        authorities.add(new SimpleGrantedAuthority("ROLE_" + role.name()));
        permissionService.findPermissionCodesByRole(role)
                .forEach(p -> authorities.add(new SimpleGrantedAuthority(p)));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(principal, null, authorities));
    }
}
