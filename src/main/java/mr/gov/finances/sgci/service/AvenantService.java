package mr.gov.finances.sgci.service;

import lombok.RequiredArgsConstructor;
import mr.gov.finances.sgci.domain.document.DocumentCodeValidator;
import mr.gov.finances.sgci.domain.document.DocumentDepotPolicy;
import mr.gov.finances.sgci.domain.entity.Avenant;
import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.DemandeCorrection;
import mr.gov.finances.sgci.domain.entity.Dqe;
import mr.gov.finances.sgci.domain.entity.Marche;
import mr.gov.finances.sgci.domain.entity.ModeleFiscal;
import mr.gov.finances.sgci.domain.entity.Utilisateur;
import mr.gov.finances.sgci.domain.enums.AuditAction;
import mr.gov.finances.sgci.domain.enums.NotificationType;
import mr.gov.finances.sgci.domain.enums.ProcessusDocument;
import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.domain.enums.StatutAvenant;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;
import mr.gov.finances.sgci.domain.enums.StatutDemande;
import mr.gov.finances.sgci.domain.enums.StatutMarche;
import mr.gov.finances.sgci.domain.enums.StatutTransfert;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;
import mr.gov.finances.sgci.repository.AvenantRepository;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.DemandeCorrectionRepository;
import mr.gov.finances.sgci.repository.DocumentAvenantRepository;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
import mr.gov.finances.sgci.repository.UtilisationCreditRepository;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.web.dto.ApplicationAvenantRequest;
import mr.gov.finances.sgci.web.dto.AvenantDto;
import mr.gov.finances.sgci.web.dto.CreateAvenantRequest;
import mr.gov.finances.sgci.web.dto.ModifierAvenantRequest;
import mr.gov.finances.sgci.web.exception.ApiErrorCode;
import mr.gov.finances.sgci.web.exception.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Le cycle de l'avenant (équipe, octobre 2026) : Déposé → En cours de traitement → Adopté →
 * Appliqué, ou Rejeté.
 *
 * <ol>
 *   <li>L'entreprise ou l'autorité contractante le dépose sur son crédit ouvert, avec ses pièces.</li>
 *   <li>La DGTCP le prend en charge pour l'examiner.</li>
 *   <li>Le Président le valide. Sans impact financier, il est adopté. Avec impact, le système crée
 *       la demande de correction en brouillon, pré-remplie ; l'autorité la complète et la soumet, et
 *       elle suit le circuit habituel. L'avenant n'est adopté qu'avec elle
 *       ({@link AvenantSuiviCorrection}).</li>
 *   <li>La DGTCP l'applique : le crédit passe {@code MODIFIE} et, pour un avenant financier, ses
 *       soldes sont recalculés — consommé conservé, restant remplacé.</li>
 * </ol>
 *
 * <p>La DGTCP rejette à l'examen, le Président à la validation. Une fois la correction créée, c'est
 * elle qui décide.
 */
@Service
@RequiredArgsConstructor
public class AvenantService {

    public static final String PREFIX_AVENANT = "AV";

    private static final Set<StatutCertificat> CREDIT_OUVERT = EnumSet.of(StatutCertificat.OUVERT, StatutCertificat.MODIFIE);
    private static final Set<Role> DEPOSANTS = EnumSet.of(Role.ENTREPRISE, Role.AUTORITE_CONTRACTANTE,
            Role.AUTORITE_UPM, Role.AUTORITE_UEP);
    /** Une utilisation dans l'un de ces statuts a déjà touché les soldes, ou n'y touchera jamais. */
    private static final Set<StatutUtilisation> UTILISATION_TERMINEE = EnumSet.of(StatutUtilisation.BROUILLON,
            StatutUtilisation.LIQUIDEE, StatutUtilisation.APUREE, StatutUtilisation.REJETEE, StatutUtilisation.CLOTUREE);

    private final AvenantRepository repository;
    private final CertificatCreditRepository certificatRepository;
    private final DemandeCorrectionRepository demandeRepository;
    private final UtilisationCreditRepository utilisationRepository;
    private final UtilisateurRepository utilisateurRepository;
    private final CertificatCreditService certificatCreditService;
    private final ReferenceSequenceGenerator referenceSequenceGenerator;
    private final DossierGedService dossierGedService;
    private final NotificationService notificationService;
    private final AuditService auditService;
    private final DocumentAvenantRepository documentAvenantRepository;
    private final mr.gov.finances.sgci.repository.DocumentRepository documentRepository;
    private final DocumentRequirementValidator requirementValidator;

    // ── lectures ────────────────────────────────────────────────────────────────────────────

    @Transactional(readOnly = true)
    public List<AvenantDto> findAll(AuthenticatedUser user) {
        return repository.findAll().stream()
                .filter(a -> certificatCreditService.canAccessCertificat(a.getCertificatCredit().getId(), user))
                .sorted(Comparator.comparing(Avenant::getId, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<AvenantDto> findByCertificat(Long certificatId, AuthenticatedUser user) {
        if (!certificatCreditService.canAccessCertificat(certificatId, user)) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé : crédit hors périmètre");
        }
        return repository.findByCertificatCreditId(certificatId).stream()
                .sorted(Comparator.comparing(Avenant::getId, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public AvenantDto findById(Long id, AuthenticatedUser user) {
        return toDto(charger(id, user));
    }

    /** Les pièces obligatoires de la GED (MODIFICATION_CI), hors celles qui ne sont pas encore dues. */
    private void exigerPiecesObligatoires(Avenant a, Set<String> pasEncoreDues) {
        List<String> presentes = new ArrayList<>(pasEncoreDues);
        documentAvenantRepository.findByAvenantIdAndActifTrue(a.getId())
                .forEach(d -> presentes.add(d.getCodeDocument()));
        requirementValidator.assertRequiredDocumentsPresent(ProcessusDocument.MODIFICATION_CI, presentes);
    }

    /** L'avenant, s'il est dans le périmètre de l'appelant : celui de son crédit. */
    public Avenant charger(Long id, AuthenticatedUser user) {
        Avenant a = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Avenant non trouvé: " + id));
        if (!certificatCreditService.canAccessCertificat(a.getCertificatCredit().getId(), user)) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé : avenant hors périmètre");
        }
        return a;
    }

    /**
     * Qui peut joindre cette pièce à cet avenant, et quand.
     *
     * <p>Les pièces du dépôt accompagnent l'avenant tant qu'il est déposé : la prise en charge par la
     * DGTCP les clôt. La décision de la Commission, elle, n'existe qu'après l'examen : le Président
     * (ou l'administrateur qui le supplée) la joint une fois l'avenant pris en charge, jusqu'à son
     * application.
     */
    @Transactional(readOnly = true)
    public void verifierDepotPiece(Long id, String codeDocument, AuthenticatedUser user) {
        Avenant a = charger(id, user);
        String code = DocumentCodeValidator.normalize(codeDocument);
        if (!DocumentDepotPolicy.estRecuDeDepot(code)
                && DocumentDepotPolicy.horsDepot(ProcessusDocument.MODIFICATION_CI).contains(code)) {
            Role role = user != null ? user.getRole() : null;
            if (role != Role.PRESIDENT && role != Role.ADMIN_SI) {
                throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                        "Cette pièce est produite par la Commission : le Président la joint");
            }
            if (a.getStatut() != StatutAvenant.EN_COURS_TRAITEMENT && a.getStatut() != StatutAvenant.ADOPTE) {
                throw ApiException.conflict(ApiErrorCode.CONFLICT,
                        "La décision de la Commission se joint une fois l'avenant pris en charge, avant son application");
            }
            return;
        }
        if (user == null || !DEPOSANTS.contains(user.getRole())) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Les pièces du dépôt sont jointes par l'entreprise ou l'autorité contractante");
        }
        if (a.getStatut() != StatutAvenant.DEPOSE) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT,
                    "Les pièces se déposent tant que l'avenant n'est pas pris en charge");
        }
    }

    // ── dépôt ───────────────────────────────────────────────────────────────────────────────

    @Transactional
    public AvenantDto deposer(CreateAvenantRequest request, AuthenticatedUser user) {
        Role role = user != null ? user.getRole() : null;
        if (!DEPOSANTS.contains(role)) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Un avenant est déposé par l'entreprise ou l'autorité contractante");
        }
        CertificatCredit certificat = certificatRepository.findById(request.getCertificatCreditId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND,
                        "Crédit d'impôt non trouvé: " + request.getCertificatCreditId()));
        if (!certificatCreditService.canAccessCertificat(certificat.getId(), user)) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé : crédit hors périmètre");
        }
        if (!CREDIT_OUVERT.contains(certificat.getStatut())) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Un avenant ne se dépose que sur un crédit ouvert (statut actuel : " + certificat.getStatut() + ")");
        }
        // Le formulaire fait choisir le marché, puis l'un de ses crédits : les deux doivent concorder.
        if (request.getMarcheId() != null) {
            Marche marcheDuCredit = certificat.getDemandeCorrection() != null
                    ? certificat.getDemandeCorrection().getMarche() : null;
            if (marcheDuCredit == null || !request.getMarcheId().equals(marcheDuCredit.getId())) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                        "Le crédit choisi n'appartient pas au marché sélectionné");
            }
        }
        exigerCreditsProposes(request.getType(), request.getCreditExterieurPropose(), request.getCreditInterieurPropose());
        refuserSiTvaTransferee(request.getType(), certificat);
        Avenant a = repository.save(Avenant.builder()
                .numero(referenceSequenceGenerator.next(PREFIX_AVENANT))
                .type(request.getType())
                .statut(StatutAvenant.DEPOSE)
                .motif(request.getMotif())
                .dateSignature(request.getDateSignature())
                .creditExterieurPropose(request.getCreditExterieurPropose())
                .creditInterieurPropose(request.getCreditInterieurPropose())
                .certificatCredit(certificat)
                .deposeParUtilisateurId(user.getUserId())
                .dateDepot(Instant.now())
                .build());
        AvenantDto dto = toDto(a);
        auditService.log(AuditAction.CREATE, "Avenant", String.valueOf(a.getId()), dto);
        notifier(a, "Nouvel avenant " + a.getNumero() + " déposé : à examiner par la DGTCP");
        return dto;
    }

    /**
     * Un avenant financier ne s'applique pas à un crédit dont la TVA à l'importation a été
     * transférée. Le refus n'existait qu'à l'application, après tout le circuit (DGTCP, Président) :
     * il est maintenant opposé dès le dépôt, et rappelé à chaque étape (recette, R27).
     */
    private static void refuserSiTvaTransferee(mr.gov.finances.sgci.domain.enums.TypeAvenant type, CertificatCredit c) {
        if (type == mr.gov.finances.sgci.domain.enums.TypeAvenant.FINANCIER && c != null
                && c.getTransfertCredit() != null
                && c.getTransfertCredit().getStatut() == StatutTransfert.TRANSFERE) {
            throw ApiException.conflict(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Avenant financier impossible : la TVA à l'importation de ce crédit a été transférée.");
        }
    }

    /** Un avenant financier précise les crédits proposés, positifs ou nuls. */
    private static void exigerCreditsProposes(mr.gov.finances.sgci.domain.enums.TypeAvenant type,
                                              BigDecimal ext, BigDecimal inte) {
        if (type == mr.gov.finances.sgci.domain.enums.TypeAvenant.FINANCIER
                && ((ext == null && inte == null) || (ext != null && ext.signum() < 0) || (inte != null && inte.signum() < 0))) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Un avenant financier précise les crédits proposés (extérieur et intérieur, positifs ou nuls)");
        }
    }

    /**
     * L'avenant, s'il est encore entre les mains de son déposant : déposé (pas encore pris en charge
     * par la DGTCP) et déposé par l'appelant lui-même.
     */
    private Avenant chargerPourSonDeposant(Long id, AuthenticatedUser user, String geste) {
        Avenant a = charger(id, user);
        if (user == null || user.getUserId() == null || !user.getUserId().equals(a.getDeposeParUtilisateurId())) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Seul le déposant de l'avenant peut le " + geste);
        }
        if (a.getStatut() != StatutAvenant.DEPOSE) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT,
                    "Cet avenant est " + libelle(a.getStatut()) + " : il ne peut plus être " + participe(geste)
                            + ". Seul un avenant déposé, pas encore pris en charge par la DGTCP, peut l'être.");
        }
        return a;
    }

    /** Correction par le déposant avant la prise en charge : type, motif, date et crédits proposés. */
    @Transactional
    public AvenantDto modifier(Long id, ModifierAvenantRequest request, AuthenticatedUser user) {
        Avenant a = chargerPourSonDeposant(id, user, "modifier");
        exigerCreditsProposes(request.getType(), request.getCreditExterieurPropose(), request.getCreditInterieurPropose());
        refuserSiTvaTransferee(request.getType(), a.getCertificatCredit());
        boolean financier = request.getType() == mr.gov.finances.sgci.domain.enums.TypeAvenant.FINANCIER;
        a.setType(request.getType());
        a.setMotif(request.getMotif());
        a.setDateSignature(request.getDateSignature());
        a.setCreditExterieurPropose(financier ? request.getCreditExterieurPropose() : null);
        a.setCreditInterieurPropose(financier ? request.getCreditInterieurPropose() : null);
        return enregistrer(a, null, "Avenant " + a.getNumero() + " modifié par son déposant");
    }

    /** Retrait par le déposant avant la prise en charge : l'avenant passe ANNULE et sort du circuit. */
    @Transactional
    public AvenantDto retirer(Long id, String motif, AuthenticatedUser user) {
        Avenant a = chargerPourSonDeposant(id, user, "retirer");
        a.setStatut(StatutAvenant.ANNULE);
        if (motif != null && !motif.isBlank()) {
            a.setMotifRejet(motif.trim());
        }
        return enregistrer(a, null, "Avenant " + a.getNumero() + " retiré par son déposant"
                + (motif != null && !motif.isBlank() ? " : " + motif.trim() : ""));
    }

    // ── instruction ─────────────────────────────────────────────────────────────────────────

    @Transactional
    public AvenantDto prendreEnCharge(Long id, String motif, AuthenticatedUser user) {
        exigerActeur(user, Role.DGTCP, motif, "La prise en charge d'un avenant revient à la DGTCP");
        Avenant a = charger(id, user);
        exigerStatut(a, StatutAvenant.DEPOSE, "prendre en charge");
        refuserSiTvaTransferee(a.getType(), a.getCertificatCredit());
        // Les pièces du dépôt se joignent tant que l'avenant est déposé : la prise en charge les clôt,
        // c'est donc là que celles que la GED rend obligatoires sont exigées. La décision de la
        // Commission n'existe pas encore : elle est réputée présente ici et exigée à la validation.
        exigerPiecesObligatoires(a, DocumentDepotPolicy.horsDepot(ProcessusDocument.MODIFICATION_CI));
        a.setStatut(StatutAvenant.EN_COURS_TRAITEMENT);
        a.setExamineParId(user.getUserId());
        a.setDateExamen(Instant.now());
        return enregistrer(a, motif, "Avenant " + a.getNumero() + " pris en charge par la DGTCP : en attente de la validation du Président");
    }

    @Transactional
    public AvenantDto valider(Long id, String motif, AuthenticatedUser user) {
        exigerActeur(user, Role.PRESIDENT, motif, "La validation d'un avenant revient au Président");
        Avenant a = charger(id, user);
        exigerStatut(a, StatutAvenant.EN_COURS_TRAITEMENT, "valider");
        if (a.getDemandeCorrection() != null) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT,
                    "Avenant déjà validé : sa demande de correction suit son circuit");
        }
        refuserSiTvaTransferee(a.getType(), a.getCertificatCredit());
        exigerPiecesObligatoires(a, Set.of());
        a.setValideParId(user.getUserId());
        a.setDateValidation(Instant.now());
        if (!a.estFinancier()) {
            a.setStatut(StatutAvenant.ADOPTE);
            return enregistrer(a, motif, "Avenant " + a.getNumero() + " adopté : à appliquer par la DGTCP");
        }
        a.setDemandeCorrection(creerDemandeDeCorrection(a));
        return enregistrer(a, motif, "Avenant " + a.getNumero() + " validé : sa demande de correction est créée, "
                + "à compléter et soumettre par l'autorité contractante");
    }

    @Transactional
    public AvenantDto rejeter(Long id, String motif, AuthenticatedUser user) {
        if (motif == null || motif.isBlank()) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED, "Le motif du rejet est obligatoire");
        }
        Role role = user != null ? user.getRole() : null;
        if (role != Role.DGTCP && role != Role.PRESIDENT && role != Role.ADMIN_SI) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Un avenant est rejeté par la DGTCP à l'examen ou par le Président à la validation");
        }
        Avenant a = charger(id, user);
        boolean rejetable = a.getStatut() == StatutAvenant.DEPOSE
                || (a.getStatut() == StatutAvenant.EN_COURS_TRAITEMENT && a.getDemandeCorrection() == null);
        if (!rejetable) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT, a.getDemandeCorrection() != null
                    ? "Rejet impossible : la demande de correction de l'avenant décide désormais de son sort"
                    : "Rejet impossible : cet avenant est déjà " + libelle(a.getStatut()) + ".");
        }
        if (role == Role.PRESIDENT && a.getStatut() != StatutAvenant.EN_COURS_TRAITEMENT) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT, "Le Président se prononce après l'examen de la DGTCP");
        }
        a.setStatut(StatutAvenant.REJETE);
        a.setMotifRejet(motif.trim());
        return enregistrer(a, role == Role.ADMIN_SI ? motif : null, "Avenant " + a.getNumero() + " rejeté : " + motif.trim());
    }

    // ── application ─────────────────────────────────────────────────────────────────────────

    @Transactional
    public AvenantDto appliquer(Long id, ApplicationAvenantRequest recap, AuthenticatedUser user) {
        if (user == null || user.getRole() != Role.DGTCP) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "L'application d'un avenant revient à la DGTCP");
        }
        Avenant a = charger(id, user);
        exigerStatut(a, StatutAvenant.ADOPTE, "appliquer");
        CertificatCredit c = a.getCertificatCredit();
        if (!CREDIT_OUVERT.contains(c.getStatut())) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Le crédit doit être ouvert pour appliquer l'avenant (statut actuel : " + c.getStatut() + ")");
        }
        List<String> enCours = utilisationRepository.findByCertificatCreditId(c.getId()).stream()
                .filter(u -> !UTILISATION_TERMINEE.contains(u.getStatut()))
                .map(u -> u.getReference() != null ? u.getReference() : "#" + u.getId())
                .collect(Collectors.toList());
        if (!enCours.isEmpty()) {
            throw ApiException.conflict(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Application impossible : des utilisations sont en cours sur ce crédit (" + String.join(", ", enCours)
                            + "). Leurs montants ne sont pas encore dans les soldes ; attendez leur liquidation ou leur apurement.");
        }
        if (a.estFinancier() && c.getTransfertCredit() != null
                && c.getTransfertCredit().getStatut() == StatutTransfert.TRANSFERE) {
            throw ApiException.conflict(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Application impossible : la TVA à l'importation de ce crédit a été transférée");
        }

        a.setMontantCordonAvant(c.getMontantCordon());
        a.setMontantTVAInterieureAvant(c.getMontantTVAInterieure());
        a.setSoldeCordonAvant(c.getSoldeCordon());
        a.setSoldeTVAAvant(c.getSoldeTVA());
        a.setTvaImportationRestanteAvant(c.getTvaImportationDouane());
        if (a.estFinancier()) {
            certificatCreditService.appliquerRecapitulatifAvenant(c, recap);
        }
        // Le seul chemin vers MODIFIE : la transition manuelle reste interdite.
        c.setStatut(StatutCertificat.MODIFIE);
        certificatRepository.save(c);
        a.setMontantCordonApres(c.getMontantCordon());
        a.setMontantTVAInterieureApres(c.getMontantTVAInterieure());
        a.setSoldeCordonApres(c.getSoldeCordon());
        a.setSoldeTVAApres(c.getSoldeTVA());
        a.setTvaImportationRestanteApres(c.getTvaImportationDouane());
        a.setStatut(StatutAvenant.APPLIQUE);
        a.setAppliqueParId(user.getUserId());
        a.setDateApplication(Instant.now());
        marquerMarcheAvenant(c, a);
        return enregistrer(a, null, "Avenant " + a.getNumero() + " appliqué : le crédit est mis à jour");
    }

    /**
     * Le marché du crédit porte désormais un avenant : il passe AVENANT, statut que rien ne posait
     * jusque-là. Un marché clôturé ou annulé garde son statut.
     */
    private void marquerMarcheAvenant(CertificatCredit c, Avenant a) {
        Marche m = c.getDemandeCorrection() != null ? c.getDemandeCorrection().getMarche() : null;
        if (m == null || (m.getStatut() != null && m.getStatut() != StatutMarche.EN_COURS)) {
            return;
        }
        m.setStatut(StatutMarche.AVENANT);
        auditService.log(AuditAction.UPDATE, "Marche", String.valueOf(m.getId()),
                Map.of("statut", StatutMarche.AVENANT.name(), "avenantId", a.getId()));
    }

    // ── la demande de correction d'un avenant financier ────────────────────────────────────

    /**
     * Crée la demande de correction d'un avenant financier, en brouillon, pré-remplie depuis la
     * demande d'origine du crédit : même autorité, même titulaire, même convention, et les crédits
     * proposés. L'autorité la complète et la soumet. Elle n'est pas rattachée au marché : ce lien
     * un-pour-un reste celui de la demande d'origine.
     */
    private DemandeCorrection creerDemandeDeCorrection(Avenant a) {
        DemandeCorrection origine = a.getCertificatCredit().getDemandeCorrection();
        if (origine == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Ce crédit n'a pas de demande de correction d'origine : la correction de l'avenant ne peut pas être pré-remplie");
        }
        String intitule = origine.getMarche() != null && origine.getMarche().getIntitule() != null
                ? origine.getMarche().getIntitule() : origine.getIntituleMarche();
        DemandeCorrection d = DemandeCorrection.builder()
                .numero("DC-" + Instant.now().getEpochSecond() + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase())
                .reference(referenceSequenceGenerator.next(ReferenceSequenceGenerator.PREFIX_DEMANDE_CORRECTION))
                .dateDepot(Instant.now())
                .statut(StatutDemande.BROUILLON)
                .intituleMarche((intitule != null ? intitule + " — " : "") + "avenant " + a.getNumero())
                .referenceAppelOffre(origine.getReferenceAppelOffre())
                .creditExterieur(nz(a.getCreditExterieurPropose()))
                .creditInterieur(nz(a.getCreditInterieurPropose()))
                .autoriteContractante(origine.getAutoriteContractante())
                .entreprise(origine.getEntreprise())
                .groupement(origine.getGroupement())
                .convention(origine.getConvention())
                .build();
        d.setModeleFiscal(ModeleFiscal.builder().demandeCorrection(d).build());
        d.setDqe(Dqe.builder().demandeCorrection(d).build());
        d = demandeRepository.save(d);
        reprendrePiecesDeLAvenant(a, d);
        dossierGedService.ensureCreatedForDemandeCorrection(d.getId());
        auditService.log(AuditAction.CREATE, "DemandeCorrection", String.valueOf(d.getId()),
                Map.of("avenantId", a.getId(), "reference", d.getReference()));
        return d;
    }

    /**
     * Les pièces de l'avenant (avenant au contrat, note de service…) accompagnent sa demande de
     * correction : sans elles, les membres qui visent ne voyaient que le reçu de dépôt (recette,
     * R26). Le fichier n'est pas dupliqué, seule la fiche de la pièce l'est.
     */
    private void reprendrePiecesDeLAvenant(Avenant a, DemandeCorrection d) {
        for (mr.gov.finances.sgci.domain.entity.DocumentAvenant piece : documentAvenantRepository.findByAvenantIdAndActifTrue(a.getId())) {
            if (DocumentDepotPolicy.estRecuDeDepot(piece.getCodeDocument())) {
                continue;   // la demande aura son propre reçu
            }
            documentRepository.save(mr.gov.finances.sgci.domain.entity.Document.builder()
                    .codeDocument(piece.getCodeDocument())
                    .nomFichier(piece.getNomFichier())
                    .chemin(piece.getChemin())
                    .dateUpload(piece.getDateUpload() != null ? piece.getDateUpload() : Instant.now())
                    .taille(piece.getTaille())
                    .demandeCorrection(d)
                    .build());
        }
    }

    // ── outils ──────────────────────────────────────────────────────────────────────────────

    /** Le rôle attendu, ou l'administrateur qui s'y substitue avec un motif. */
    private static void exigerActeur(AuthenticatedUser user, Role attendu, String motif, String refus) {
        Role role = user != null ? user.getRole() : null;
        if (role == attendu) {
            return;
        }
        if (role == Role.ADMIN_SI) {
            if (motif == null || motif.isBlank()) {
                throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                        "Le motif est obligatoire pour une substitution administrative");
            }
            return;
        }
        throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, refus);
    }

    private static void exigerStatut(Avenant a, StatutAvenant attendu, String geste) {
        if (a.getStatut() != attendu) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT,
                    "Impossible " + (commenceParUneVoyelle(geste) ? "d'" : "de ") + geste + " l'avenant : il est "
                            + libelle(a.getStatut()) + ", alors qu'il doit être " + libelle(attendu) + ".");
        }
    }

    /** Le statut tel que l'utilisateur le lit, dans les messages d'erreur. */
    static String libelle(StatutAvenant statut) {
        if (statut == null) {
            return "sans statut";
        }
        return switch (statut) {
            case DEPOSE -> "déposé";
            case EN_COURS_TRAITEMENT -> "en cours de traitement";
            case ADOPTE -> "adopté";
            case APPLIQUE -> "appliqué";
            case REJETE -> "rejeté";
            case ANNULE -> "retiré";
        };
    }

    private static String participe(String geste) {
        return geste.endsWith("er") ? geste.substring(0, geste.length() - 2) + "é" : geste;
    }

    private static boolean commenceParUneVoyelle(String mot) {
        return !mot.isEmpty() && "aeéèêiouy".indexOf(Character.toLowerCase(mot.charAt(0))) >= 0;
    }

    private AvenantDto enregistrer(Avenant a, String motifSubstitution, String message) {
        a = repository.save(a);
        AvenantDto dto = toDto(a);
        if (motifSubstitution != null && !motifSubstitution.isBlank()) {
            auditService.log(AuditAction.ADMIN_CORRECTION, "Avenant", String.valueOf(a.getId()), dto, motifSubstitution);
        } else {
            auditService.log(AuditAction.UPDATE, "Avenant", String.valueOf(a.getId()), dto);
        }
        notifier(a, message);
        return dto;
    }

    /** Le déposant, la DGTCP et le Président. */
    private void notifier(Avenant a, String message) {
        List<Long> ids = new ArrayList<>();
        if (a.getDeposeParUtilisateurId() != null) {
            ids.add(a.getDeposeParUtilisateurId());
        }
        Stream.of(Role.DGTCP, Role.PRESIDENT)
                .flatMap(r -> utilisateurRepository.findByRoleAndActifTrue(r).stream())
                .map(Utilisateur::getId)
                .forEach(ids::add);
        Map<String, Object> payload = new HashMap<>();
        payload.put("avenantId", a.getId());
        payload.put("statut", a.getStatut() != null ? a.getStatut().name() : null);
        notificationService.notifyUsers(ids.stream().filter(Objects::nonNull).distinct().toList(),
                NotificationType.MODIFICATION_STATUT_CHANGE, "Avenant", a.getId(), message, payload);
    }

    private AvenantDto toDto(Avenant a) {
        CertificatCredit c = a.getCertificatCredit();
        DemandeCorrection origine = c != null ? c.getDemandeCorrection() : null;
        DemandeCorrection d = a.getDemandeCorrection();
        // L'avenant modifie le marché du crédit : celui de la demande de correction d'origine.
        Marche marche = origine != null ? origine.getMarche() : null;
        return AvenantDto.builder()
                .id(a.getId())
                .numero(a.getNumero())
                .type(a.getType())
                .statut(a.getStatut())
                .motif(a.getMotif())
                .dateSignature(a.getDateSignature())
                .certificatCreditId(c != null ? c.getId() : null)
                .certificatNumero(c != null ? c.getNumero() : null)
                .certificatReference(c != null ? c.getReference() : null)
                .marcheId(marche != null ? marche.getId() : null)
                .marcheNumero(marche != null ? marche.getNumeroMarche() : null)
                .marcheIntitule(marche != null ? marche.getIntitule() : null)
                .entrepriseId(c != null && c.getEntreprise() != null ? c.getEntreprise().getId() : null)
                .entrepriseNom(c != null && c.getEntreprise() != null ? c.getEntreprise().getRaisonSociale() : null)
                .autoriteContractanteId(origine != null && origine.getAutoriteContractante() != null ? origine.getAutoriteContractante().getId() : null)
                .autoriteContractanteNom(origine != null && origine.getAutoriteContractante() != null ? origine.getAutoriteContractante().getNom() : null)
                .deposeParUtilisateurId(a.getDeposeParUtilisateurId())
                .dateDepot(a.getDateDepot())
                .creditExterieurPropose(a.getCreditExterieurPropose())
                .creditInterieurPropose(a.getCreditInterieurPropose())
                .demandeCorrectionId(d != null ? d.getId() : null)
                .demandeCorrectionReference(d != null ? d.getReference() : null)
                .demandeCorrectionStatut(d != null ? d.getStatut() : null)
                .dateExamen(a.getDateExamen())
                .dateValidation(a.getDateValidation())
                .dateApplication(a.getDateApplication())
                .motifRejet(a.getMotifRejet())
                .montantCordonAvant(a.getMontantCordonAvant())
                .montantCordonApres(a.getMontantCordonApres())
                .montantTVAInterieureAvant(a.getMontantTVAInterieureAvant())
                .montantTVAInterieureApres(a.getMontantTVAInterieureApres())
                .soldeCordonAvant(a.getSoldeCordonAvant())
                .soldeCordonApres(a.getSoldeCordonApres())
                .soldeTVAAvant(a.getSoldeTVAAvant())
                .soldeTVAApres(a.getSoldeTVAApres())
                .tvaImportationRestanteAvant(a.getTvaImportationRestanteAvant())
                .tvaImportationRestanteApres(a.getTvaImportationRestanteApres())
                .build();
    }

    private static BigDecimal nz(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }
}
