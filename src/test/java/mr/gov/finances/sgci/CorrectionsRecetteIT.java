package mr.gov.finances.sgci;

import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.Convention;
import mr.gov.finances.sgci.domain.entity.Entreprise;
import mr.gov.finances.sgci.domain.entity.Marche;
import mr.gov.finances.sgci.domain.entity.SousTraitance;
import mr.gov.finances.sgci.domain.entity.Utilisateur;
import mr.gov.finances.sgci.domain.enums.StatutConvention;
import mr.gov.finances.sgci.domain.enums.StatutMarche;
import mr.gov.finances.sgci.domain.enums.StatutSousTraitance;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.ConventionRepository;
import mr.gov.finances.sgci.repository.MarcheRepository;
import mr.gov.finances.sgci.repository.SousTraitanceRepository;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.service.CertificatCreditService;
import mr.gov.finances.sgci.service.ConventionService;
import mr.gov.finances.sgci.service.MarcheService;
import mr.gov.finances.sgci.web.exception.ApiErrorCode;
import mr.gov.finances.sgci.web.exception.ApiException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Anomalies de la recette du 17-18 décembre 2026 corrigées côté serveur : chaque test rejoue le
 * geste qui passait à tort, ou qui échouait à tort.
 *
 * <p>Niveau service : Tomcat ne démarre pas sur ce poste.
 */
@SpringBootTest
@ActiveProfiles("test")
class CorrectionsRecetteIT {

    @Autowired private ConventionService conventionService;
    @Autowired private ConventionRepository conventionRepository;
    @Autowired private MarcheService marcheService;
    @Autowired private MarcheRepository marcheRepository;
    @Autowired private CertificatCreditService certificatService;
    @Autowired private CertificatCreditRepository certificatRepository;
    @Autowired private SousTraitanceRepository sousTraitanceRepository;
    @Autowired private UtilisateurRepository utilisateurRepository;
    @Autowired private mr.gov.finances.sgci.repository.EntrepriseRepository entrepriseRepository;
    @Autowired private mr.gov.finances.sgci.service.DemandeRattachementService rattachementService;
    @Autowired private mr.gov.finances.sgci.service.EntrepriseService entrepriseService;
    @Autowired private mr.gov.finances.sgci.service.GroupementService groupementService;

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    // ── R43 : une décision sur une convention se prend une fois, avec le bon droit ─────────────

    @Test
    @Transactional
    void uneConventionRejeteeNeSeRevalidePas() {
        Convention c = convention(StatutConvention.REJETE);
        AuthenticatedUser dgb = connecter("dgb", "convention.validate", "convention.reject");

        assertThatThrownBy(() -> conventionService.updateStatut(c.getId(), StatutConvention.VALIDE, dgb.getUserId(), null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getCode()).isEqualTo(ApiErrorCode.WORKFLOW_TRANSITION_INVALID));
        assertThat(conventionRepository.findById(c.getId()).orElseThrow().getStatut()).isEqualTo(StatutConvention.REJETE);
    }

    @Test
    @Transactional
    void sansLeDroitDeValider_laDgbNeValidePas() {
        Convention c = convention(StatutConvention.EN_ATTENTE);
        AuthenticatedUser dgb = connecter("dgb", "convention.reject");

        assertThatThrownBy(() -> conventionService.updateStatut(c.getId(), StatutConvention.VALIDE, dgb.getUserId(), null))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getCode()).isEqualTo(ApiErrorCode.ACCESS_DENIED));

        // Le droit qu'elle détient, lui, passe.
        assertThat(conventionService.updateStatut(c.getId(), StatutConvention.REJETE, dgb.getUserId(), "Pièces manquantes")
                .getStatut()).isEqualTo(StatutConvention.REJETE);
    }

    @Test
    @Transactional
    void unRejetDeConventionSeMotive() {
        Convention c = convention(StatutConvention.EN_ATTENTE);
        AuthenticatedUser dgb = connecter("dgb", "convention.validate", "convention.reject");

        assertThatThrownBy(() -> conventionService.updateStatut(c.getId(), StatutConvention.REJETE, dgb.getUserId(), " "))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getCode()).isEqualTo(ApiErrorCode.VALIDATION_FAILED));
        assertThat(conventionService.updateStatut(c.getId(), StatutConvention.VALIDE, dgb.getUserId(), null)
                .getStatut()).isEqualTo(StatutConvention.VALIDE);
    }

    // ── R41 : un marché s'annule par sa route, sans renvoyer toutes ses données ────────────────

    @Test
    @Transactional
    void unMarcheSansDemandeSAnnule() {
        Marche m = marcheRepository.saveAndFlush(Marche.builder()
                .numeroMarche("MP-ANNUL-" + System.nanoTime())
                .intitule("Marché à annuler")
                .montantContratHt(BigDecimal.TEN)
                .statut(StatutMarche.EN_COURS)
                .convention(convention(StatutConvention.VALIDE))
                .autoriteContractante(utilisateurRepository.findByUsername("ac").orElseThrow().getAutoriteContractante())
                .build());

        assertThat(marcheService.annuler(m.getId(), compte("president")).getStatut()).isEqualTo(StatutMarche.ANNULE);
        assertThat(marcheRepository.findById(m.getId()).orElseThrow().getNumeroMarche())
                .as("seul le statut change").isEqualTo(m.getNumeroMarche());
    }

    @Test
    @Transactional
    void unMarcheQuiPorteUnCreditNeSAnnulePas() {
        CertificatCredit credit = certificatRepository.findAll().stream()
                .filter(c -> c.getStatut() != mr.gov.finances.sgci.domain.enums.StatutCertificat.ANNULE
                        && c.getDemandeCorrection() != null && c.getDemandeCorrection().getMarche() != null)
                .findFirst().orElse(null);
        if (credit == null) {
            return;   // jeu de démonstration sans crédit rattaché à un marché
        }
        Marche m = credit.getDemandeCorrection().getMarche();
        if (m.getStatut() == StatutMarche.ANNULE || m.getStatut() == StatutMarche.CLOTURE) {
            return;
        }
        assertThatThrownBy(() -> marcheService.annuler(m.getId(), compte("president")))
                .isInstanceOf(ApiException.class);
        assertThat(marcheRepository.findById(m.getId()).orElseThrow().getStatut()).isNotEqualTo(StatutMarche.ANNULE);
    }

    // ── R19 : le compte d'une entreprise sous-traitante voit le crédit qu'on l'autorise à utiliser ─

    @Test
    @Transactional
    void lEntrepriseSousTraitanteAutoriseeVoitLeCredit() {
        Entreprise sienne = entrepriseRepository.saveAndFlush(Entreprise.builder()
                .raisonSociale("Sous-traitant R19").nif("ST" + System.nanoTime()).build());
        Utilisateur compteSt = utilisateurRepository.saveAndFlush(Utilisateur.builder()
                .username("st-r19-" + System.nanoTime()).passwordHash("x")
                .role(mr.gov.finances.sgci.domain.enums.Role.ENTREPRISE)
                .entreprise(sienne).actif(true).build());
        AuthenticatedUser entreprise = new AuthenticatedUser(compteSt.getId(), compteSt.getUsername(), compteSt.getRole());
        CertificatCredit dAutrui = certificatRepository.findAll().stream()
                .filter(c -> c.getEntreprise() != null)
                .findFirst().orElseThrow();

        assertThat(certificatService.canAccessCertificat(dAutrui.getId(), entreprise)).isFalse();

        SousTraitance st = sousTraitanceRepository.saveAndFlush(SousTraitance.builder()
                .reference("ST-R19-" + System.nanoTime())
                .certificatCredit(dAutrui)
                .sousTraitantEntreprise(sienne)
                .statut(StatutSousTraitance.DEMANDE)
                .dateDemande(Instant.now())
                .build());
        assertThat(certificatService.canAccessCertificat(dAutrui.getId(), entreprise))
                .as("pas encore autorisée par la DGTCP").isFalse();

        st.setStatut(StatutSousTraitance.AUTORISEE);
        sousTraitanceRepository.saveAndFlush(st);
        assertThat(certificatService.canAccessCertificat(dAutrui.getId(), entreprise)).isTrue();
        assertThat(certificatService.findAll(entreprise)).anyMatch(c -> c.getId().equals(dAutrui.getId()));
    }

    // ── R35 : un NIF déjà enregistré est refusé au dépôt, pas à l'approbation ──────────────────

    @Test
    @Transactional
    void uneInscriptionReprenantUnNifConnuEstRefuseeAuDepot() {
        Entreprise connue = entrepriseRepository.findAll().stream()
                .filter(e -> e.getNif() != null && !e.getNif().isBlank()).findFirst().orElseThrow();
        var demande = mr.gov.finances.sgci.web.dto.CreateDemandeRattachementRequest.builder()
                .username("nif-pris-" + System.nanoTime())
                .password("MotDePasse!2026")
                .nomComplet("Doublon")
                .email("doublon@example.mr")
                .roleDemande(mr.gov.finances.sgci.domain.enums.Role.ENTREPRISE)
                .typeEntite(mr.gov.finances.sgci.domain.enums.TypeEntiteRattachement.ENTREPRISE)
                .entiteNom("Société en double " + System.nanoTime())
                .entiteNif(connue.getNif())
                .build();

        assertThatThrownBy(() -> rattachementService.deposer(demande, java.util.Map.of("MANDAT_REPRESENTATION",
                new org.springframework.mock.web.MockMultipartFile("MANDAT_REPRESENTATION", "mandat.pdf",
                        "application/pdf", "%PDF-1.4 mandat".getBytes()))))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("NIF");
    }

    // ── R40 : une annulation a ses propres motifs ──────────────────────────────────────────────

    @Test
    void lesMotifsDAnnulationNeServentPasALaCloture() {
        var annulation = mr.gov.finances.sgci.domain.enums.TypeOperationCloture.ANNULATION;
        var cloture = mr.gov.finances.sgci.domain.enums.TypeOperationCloture.CLOTURE;
        assertThat(mr.gov.finances.sgci.domain.enums.MotifCloture.FRAUDE.convientA(annulation)).isTrue();
        assertThat(mr.gov.finances.sgci.domain.enums.MotifCloture.FRAUDE.convientA(cloture)).isFalse();
        assertThat(mr.gov.finances.sgci.domain.enums.MotifCloture.SOLDE_ZERO.convientA(annulation)).isFalse();
        assertThat(mr.gov.finances.sgci.domain.enums.MotifCloture.RENONCIATION.convientA(annulation)).isTrue();
        assertThat(mr.gov.finances.sgci.domain.enums.MotifCloture.RENONCIATION.convientA(cloture)).isTrue();
    }

    // ── R29 : une entreprise ne voit pas l'annuaire ni les groupements des autres ──────────────

    @Test
    @Transactional
    void lEntrepriseNeVoitQueSaFicheEtSesGroupements() {
        AuthenticatedUser entreprise = compte("entreprise");
        Long sienne = utilisateurRepository.findById(entreprise.getUserId()).orElseThrow().getEntreprise().getId();

        assertThat(entrepriseService.findAll(entreprise)).extracting(e -> e.getId()).containsExactly(sienne);
        assertThat(groupementService.findAll(null, entreprise))
                .allMatch(g -> g.getMembreIds() != null && g.getMembreIds().contains(sienne));
        assertThat(entrepriseService.findAll(compte("president")).size()).isGreaterThan(1);
    }

    // ── fixtures ───────────────────────────────────────────────────────────────────────────────

    private Convention convention(StatutConvention statut) {
        return conventionRepository.saveAndFlush(Convention.builder()
                .reference("CONV-RECETTE-" + System.nanoTime())
                .autoriteContractante(utilisateurRepository.findByUsername("ac").orElseThrow().getAutoriteContractante())
                .intitule("Convention de recette")
                .statut(statut)
                .actif(true)
                .dateCreation(Instant.now())
                .build());
    }

    private AuthenticatedUser compte(String username) {
        Utilisateur u = utilisateurRepository.findByUsername(username).orElseThrow();
        return new AuthenticatedUser(u.getId(), u.getUsername(), u.getRole());
    }

    /** Pose l'utilisateur et ses droits, tels que le filtre JWT les relit en base. */
    private AuthenticatedUser connecter(String username, String... droits) {
        AuthenticatedUser user = compte(username);
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                user, null, Arrays.stream(droits).map(SimpleGrantedAuthority::new).toList()));
        return user;
    }
}
