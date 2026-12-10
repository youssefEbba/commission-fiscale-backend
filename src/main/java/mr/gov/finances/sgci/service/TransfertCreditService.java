package mr.gov.finances.sgci.service;

import mr.gov.finances.sgci.web.exception.ApiErrorCode;
import mr.gov.finances.sgci.web.exception.ApiException;

import lombok.RequiredArgsConstructor;
import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.TransfertCredit;
import mr.gov.finances.sgci.domain.entity.UtilisationCredit;
import mr.gov.finances.sgci.domain.enums.AuditAction;
import mr.gov.finances.sgci.domain.enums.DecisionCorrectionType;
import mr.gov.finances.sgci.domain.enums.ProcessusDocument;
import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;
import mr.gov.finances.sgci.domain.enums.RejetTempStatus;
import mr.gov.finances.sgci.domain.enums.StatutTransfert;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;
import mr.gov.finances.sgci.domain.enums.TypeUtilisation;
import mr.gov.finances.sgci.domain.enums.WorkflowEventCode;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.DecisionTransfertCreditRepository;
import mr.gov.finances.sgci.repository.TransfertCreditRepository;
import mr.gov.finances.sgci.repository.UtilisationCreditRepository;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
import mr.gov.finances.sgci.workflow.UtilisationCreditWorkflow;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.security.EffectiveIdentityService;
import mr.gov.finances.sgci.web.dto.CreateTransfertCreditRequest;
import mr.gov.finances.sgci.web.dto.TransfertCreditDto;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class TransfertCreditService {

    private final TransfertCreditRepository repository;
    private final CertificatCreditRepository certificatRepository;
    private final UtilisateurRepository utilisateurRepository;
    private final DocumentTransfertCreditService documentService;
    private final DocumentRequirementValidator requirementValidator;
    private final AuditService auditService;
    private final DecisionTransfertCreditService decisionTransfertCreditService;
    private final CertificatCreditService certificatCreditService;
    private final WorkflowNotificationHelper workflowNotificationHelper;
    private final EffectiveIdentityService effectiveIdentityService;
    private final UtilisationCreditRepository utilisationCreditRepository;
    private final UtilisationCreditWorkflow utilisationCreditWorkflow;
    private final DecisionTransfertCreditRepository decisionTransfertCreditRepository;
    private final ReferenceSequenceGenerator referenceSequenceGenerator;

    @Transactional(readOnly = true)
    public List<TransfertCreditDto> findAll(AuthenticatedUser user) {
        if (user == null || user.getRole() == null) {
            return repository.findAll().stream().map(this::toDto).collect(Collectors.toList());
        }
        if (user.getRole() == Role.ENTREPRISE) {
            mr.gov.finances.sgci.domain.entity.Utilisateur u = utilisateurRepository.findById(user.getUserId())
                    .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisateur non trouvé"));
            Long entId = effectiveIdentityService.resolveEntrepriseId(user, u);
            if (entId == null) {
                return List.of();
            }
            return repository.findByCertificatCreditEntrepriseId(entId)
                    .stream().map(this::toDto).collect(Collectors.toList());
        }
        return repository.findAll().stream().map(this::toDto).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public TransfertCreditDto findById(Long id, AuthenticatedUser user) {
        TransfertCredit t = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Transfert de crédit non trouvé: " + id));
        if (user != null && user.getRole() == Role.ENTREPRISE) {
            mr.gov.finances.sgci.domain.entity.Utilisateur u = utilisateurRepository.findById(user.getUserId())
                    .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisateur non trouvé"));
            Long entId = effectiveIdentityService.resolveEntrepriseId(user, u);
            Long sourceEntId = t.getCertificatCredit() != null && t.getCertificatCredit().getEntreprise() != null
                    ? t.getCertificatCredit().getEntreprise().getId()
                    : null;
            if (entId == null || sourceEntId == null || !entId.equals(sourceEntId)) {
                throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé: transfert hors périmètre");
            }
        }
        return toDto(t);
    }

    /**
     * Dernière ligne de transfert pour un certificat (s’il en existe une), ou {@code null}.
     */
    @Transactional(readOnly = true)
    public TransfertCreditDto findByCertificatCreditId(Long certificatCreditId, AuthenticatedUser user) {
        CertificatCredit cert = certificatRepository.findById(certificatCreditId)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat non trouvé"));
        assertTitulaireCanAccessCertificatForTransfert(cert, user);
        return repository.findFirstByCertificatCreditIdOrderByIdDesc(certificatCreditId)
                .map(this::toDto)
                .orElse(null);
    }

    private void assertTitulaireCanAccessCertificatForTransfert(CertificatCredit cert, AuthenticatedUser user) {
        if (user == null || user.getRole() == null) {
            return;
        }
        if (user.getRole() != Role.ENTREPRISE) {
            return;
        }
        mr.gov.finances.sgci.domain.entity.Utilisateur u = utilisateurRepository.findById(user.getUserId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisateur non trouvé"));
        Long entId = effectiveIdentityService.resolveEntrepriseId(user, u);
        Long titId = cert.getEntreprise() != null ? cert.getEntreprise().getId() : null;
        if (entId == null || titId == null || !entId.equals(titId)) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé: certificat hors périmètre");
        }
    }

    @Transactional
    public TransfertCreditDto create(CreateTransfertCreditRequest request, AuthenticatedUser user) {
        if (request == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Requête invalide");
        }
        if (user == null || user.getRole() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        // Le cahier des charges P7 admet l'entreprise bénéficiaire comme l'autorité contractante.
        if (user.getRole() != Role.ENTREPRISE && user.getRole() != Role.AUTORITE_CONTRACTANTE) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Seule l'entreprise bénéficiaire ou l'autorité contractante peut demander un transfert");
        }

        CertificatCredit source = certificatRepository.findById(request.getCertificatCreditId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat source non trouvé"));
        // MODIFIE : un crédit dont un avenant a été appliqué reste un crédit ouvert.
        if (source.getStatut() != StatutCertificat.OUVERT && source.getStatut() != StatutCertificat.MODIFIE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le certificat source doit être OUVERT");
        }

        mr.gov.finances.sgci.domain.entity.Utilisateur u = utilisateurRepository.findById(user.getUserId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisateur non trouvé"));
        Long myEnt = effectiveIdentityService.resolveEntrepriseId(user, u);
        if (myEnt == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Aucune entreprise liée à l'utilisateur");
        }
        if (source.getEntreprise() == null || source.getEntreprise().getId() == null
                || !source.getEntreprise().getId().equals(myEnt)) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Accès refusé: certificat source ne correspond pas à l'entreprise");
        }

        BigDecimal montantIndicatif = request.getMontant() != null
                ? request.getMontant()
                : (source.getTvaImportationDouane() != null ? source.getTvaImportationDouane() : BigDecimal.ZERO);
        if (montantIndicatif.compareTo(BigDecimal.ZERO) < 0) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Montant de transfert invalide");
        }

        Optional<TransfertCredit> dejaOpt = repository.findFirstByCertificatCreditIdOrderByIdDesc(source.getId());
        if (dejaOpt.isPresent()) {
            TransfertCredit ex = dejaOpt.get();
            StatutTransfert prev = ex.getStatut();
            if (prev == StatutTransfert.TRANSFERE) {
                throw ApiException.conflict(ApiErrorCode.CONFLICT,
                        "Un transfert a déjà été exécuté pour ce certificat; aucun second transfert n'est prévu sur le même certificat.");
            }
            if (prev == StatutTransfert.DEMANDE || prev == StatutTransfert.EN_COURS || prev == StatutTransfert.VALIDE
                    || prev == StatutTransfert.INCOMPLETE || prev == StatutTransfert.A_RECONTROLER) {
                throw ApiException.conflict(ApiErrorCode.CONFLICT, "Une demande de transfert est déjà en cours pour ce certificat.");
            }
            if (prev == StatutTransfert.REJETE || prev == StatutTransfert.ANNULEE) {
                documentService.deactivateAllForTransfert(ex.getId());
                ex.setDateDemande(Instant.now());
                ex.setMontant(montantIndicatif);
                ex.setOperationsDouaneCloturees(Boolean.TRUE.equals(request.getOperationsDouaneCloturees()));
                ex.setStatut(StatutTransfert.DEMANDE);
                ex = repository.save(ex);
                TransfertCreditDto renewed = toDto(ex);
                auditService.log(AuditAction.UPDATE, "TransfertCredit", String.valueOf(ex.getId()), renewed);
                workflowNotificationHelper.transfert(ex, WorkflowEventCode.TRANSFERT_DEMANDE, user);
                return renewed;
            }
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Statut de transfert incompatible pour une nouvelle demande: " + prev);
        }

        TransfertCredit entity = TransfertCredit.builder()
                .reference(referenceSequenceGenerator.next(ReferenceSequenceGenerator.PREFIX_TRANSFERT))
                .dateDemande(Instant.now())
                .certificatCredit(source)
                .montant(montantIndicatif)
                .operationsDouaneCloturees(Boolean.TRUE.equals(request.getOperationsDouaneCloturees()))
                .statut(StatutTransfert.DEMANDE)
                .build();

        entity = repository.save(entity);
        TransfertCreditDto result = toDto(entity);
        auditService.log(AuditAction.CREATE, "TransfertCredit", String.valueOf(entity.getId()), result);
        workflowNotificationHelper.transfert(entity, WorkflowEventCode.TRANSFERT_DEMANDE, user);
        return result;
    }

    /**
     * Retrait de la demande par l’entreprise titulaire avant exécution du transfert par DGTCP / Président.
     */
    @Transactional
    public TransfertCreditDto annuler(Long id, AuthenticatedUser user) {
        if (user == null || user.getRole() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        // L'autorité contractante peut déposer une demande : elle doit pouvoir la retirer.
        if (user.getRole() != Role.ENTREPRISE && user.getRole() != Role.AUTORITE_CONTRACTANTE) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Seul le demandeur — entreprise bénéficiaire ou autorité contractante — peut retirer la demande");
        }
        TransfertCredit transfert = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Transfert de crédit non trouvé: " + id));

        mr.gov.finances.sgci.domain.entity.Utilisateur u = utilisateurRepository.findById(user.getUserId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisateur non trouvé"));
        Long myEnt = effectiveIdentityService.resolveEntrepriseId(user, u);
        Long titId = transfert.getCertificatCredit() != null && transfert.getCertificatCredit().getEntreprise() != null
                ? transfert.getCertificatCredit().getEntreprise().getId()
                : null;
        boolean horsPerimetre = user.getRole() == Role.AUTORITE_CONTRACTANTE
                ? transfert.getCertificatCredit() == null
                        || !certificatCreditService.canAccessCertificat(transfert.getCertificatCredit().getId(), user)
                : myEnt == null || titId == null || !myEnt.equals(titId);
        if (horsPerimetre) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Annulation interdite: demande hors périmètre");
        }

        StatutTransfert st = transfert.getStatut();
        if (st == StatutTransfert.TRANSFERE || st == StatutTransfert.REJETE || st == StatutTransfert.ANNULEE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Annulation impossible pour le statut: " + st);
        }

        transfert.setStatut(StatutTransfert.ANNULEE);
        transfert = repository.save(transfert);
        TransfertCreditDto result = toDto(transfert);
        auditService.log(AuditAction.UPDATE, "TransfertCredit", String.valueOf(transfert.getId()), result);
        workflowNotificationHelper.transfert(transfert, WorkflowEventCode.TRANSFERT_ANNULE, user);
        return result;
    }

    private void assertDgtcpOuPresidentPourDecision(AuthenticatedUser user) {
        if (user == null || user.getRole() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        if (user.getRole() != Role.DGTCP && user.getRole() != Role.PRESIDENT) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Seul DGTCP ou le Président peut valider ou rejeter un transfert");
        }
    }

    /**
     * Visa d'une direction du circuit P7 : DGD, DGI ou DGTCP, chacune à son tour.
     *
     * <p>Le visa n'exécute rien : il atteste ce qui relève de la direction et fait avancer le
     * dossier. Seule l'approbation du Président déclenche l'écriture.
     */
    @Transactional
    public TransfertCreditDto viserParDirection(Long id, AuthenticatedUser user) {
        if (user == null || user.getRole() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        Role role = user.getRole();
        if (role != Role.DGD && role != Role.DGI && role != Role.DGTCP) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Ce visa appartient à la DGD, à la DGI ou à la DGTCP. "
                            + "L'approbation du Président passe par POST .../valider");
        }
        TransfertCredit transfert = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND,
                        "Transfert de crédit non trouvé: " + id));
        decisionTransfertCreditService.enregistrerVisa(transfert, role, user);

        TransfertCreditDto result = toDto(repository.findById(id).orElse(transfert));
        auditService.log(AuditAction.UPDATE, "TransfertCredit", String.valueOf(id), result);
        return result;
    }

    /**
     * Écriture du transfert selon la méthode de l'ancienne application, validée par la Commission
     * fiscale : le reste de la TVA du cordon (TVA déductible) est versé au crédit intérieur ; les
     * soldes des autres taxes douanières ne sont pas transférés et le crédit extérieur tombe à zéro.
     *
     * @return la TVA versée au crédit intérieur
     */
    static BigDecimal verserResteTvaAuCreditInterieur(CertificatCredit source) {
        BigDecimal dReste = source.getTvaImportationDouane() != null ? source.getTvaImportationDouane() : BigDecimal.ZERO;
        if (dReste.compareTo(BigDecimal.ZERO) <= 0) {
            throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.SOLDE_INSUFFISANT,
                    "Transfert impossible : le quota de TVA à l'importation est épuisé, il n'y a rien à transférer.");
        }
        BigDecimal soldeInterieur = source.getSoldeTVA() != null ? source.getSoldeTVA() : BigDecimal.ZERO;
        source.setTvaImportationDouane(BigDecimal.ZERO);
        source.setSoldeCordon(BigDecimal.ZERO);
        source.setSoldeTVA(soldeInterieur.add(dReste));
        return dReste;
    }

    @Transactional
    public TransfertCreditDto validateByDgtcp(Long id, AuthenticatedUser user) {
        if (user == null || user.getRole() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        // Circuit P7 : l'approbation finale et l'écriture appartiennent au seul Président.
        if (user.getRole() != Role.PRESIDENT) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Seul le Président approuve un transfert, après les visas DGD, DGI et DGTCP");
        }

        TransfertCredit transfert = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Transfert de crédit non trouvé: " + id));

        if (transfert.getStatut() == StatutTransfert.ANNULEE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Demande annulée par l'entreprise");
        }

        // Le visa du Président est lui-même soumis au séquencement du circuit.
        decisionTransfertCreditService.assertVisaPossible(transfert, Role.PRESIDENT);

        StatutTransfert st = transfert.getStatut();
        if (st != StatutTransfert.DEMANDE && st != StatutTransfert.EN_COURS && st != StatutTransfert.VALIDE
                && st != StatutTransfert.A_RECONTROLER) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Statut invalide pour validation: " + st);
        }
        if (!decisionTransfertCreditRepository
                .findByTransfertCredit_IdAndDecisionAndRejetTempStatus(
                        transfert.getId(), DecisionCorrectionType.REJET_TEMP, RejetTempStatus.OUVERT)
                .isEmpty()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Validation impossible: rejet(s) temporaire(s) ouvert(s) — résolvez-les via PUT .../decisions/{id}/resolve");
        }

        requirementValidator.assertRequiredDocumentsPresent(
                ProcessusDocument.TRANSFERT_CREDIT,
                documentService.findActiveDocumentTypes(transfert.getId())
        );

        // Règle métier: clôture douane obligatoire (au moins déclarative)
        if (!Boolean.TRUE.equals(transfert.getOperationsDouaneCloturees())) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Transfert impossible: opérations douane non clôturées");
        }

        CertificatCredit source = certificatRepository.findById(transfert.getCertificatCredit().getId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat source non trouvé"));
        // MODIFIE : un crédit dont un avenant a été appliqué reste un crédit ouvert.
        if (source.getStatut() != StatutCertificat.OUVERT && source.getStatut() != StatutCertificat.MODIFIE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le certificat source doit être OUVERT");
        }

        BigDecimal droitsNonTransferes = source.getSoldeCordon() != null ? source.getSoldeCordon() : BigDecimal.ZERO;
        BigDecimal soldeInterieurAvant = source.getSoldeTVA() != null ? source.getSoldeTVA() : BigDecimal.ZERO;
        BigDecimal dReste = verserResteTvaAuCreditInterieur(source);
        certificatRepository.save(source);
        auditService.log(AuditAction.UPDATE, "CertificatCredit", String.valueOf(source.getId()), Map.of(
                "action", "transfert_credit",
                "tvaVerseeAuCreditInterieur", dReste,
                "droitsNonTransferes", droitsNonTransferes,
                "soldeInterieurAvant", soldeInterieurAvant,
                "soldeInterieurApres", source.getSoldeTVA()));

        // Visa du Président tracé comme les trois précédents, avant l'écriture qu'il autorise.
        decisionTransfertCreditService.enregistrerVisa(transfert, Role.PRESIDENT, user);

        transfert.setMontant(dReste);
        cloturerUtilisationsDouanieresOuvertes(source.getId());

        transfert.setStatut(StatutTransfert.TRANSFERE);
        transfert = repository.save(transfert);

        TransfertCreditDto result = toDto(transfert);
        auditService.log(AuditAction.UPDATE, "TransfertCredit", String.valueOf(transfert.getId()), result);
        workflowNotificationHelper.transfert(transfert, WorkflowEventCode.TRANSFERT_VALIDE, user);
        return result;
    }

    /**
     * Passe en {@link StatutUtilisation#CLOTUREE} les utilisations douanières non terminées (hors LIQUIDEE / REJETEE).
     */
    private void cloturerUtilisationsDouanieresOuvertes(Long certificatCreditId) {
        for (UtilisationCredit u : utilisationCreditRepository.findByCertificatCreditId(certificatCreditId)) {
            if (u.getType() != TypeUtilisation.DOUANIER) {
                continue;
            }
            StatutUtilisation s = u.getStatut();
            if (s == StatutUtilisation.LIQUIDEE || s == StatutUtilisation.REJETEE || s == StatutUtilisation.CLOTUREE) {
                continue;
            }
            utilisationCreditWorkflow.validateTransition(s, StatutUtilisation.CLOTUREE);
            u.setStatut(StatutUtilisation.CLOTUREE);
            utilisationCreditRepository.save(u);
            auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(u.getId()),
                    Map.of("action", "cloture_suite_transfert_credit", "certificatCreditId", certificatCreditId));
        }
    }

    @Transactional
    public TransfertCreditDto rejectByDgtcp(Long id, AuthenticatedUser user) {
        assertDgtcpOuPresidentPourDecision(user);

        TransfertCredit transfert = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Transfert de crédit non trouvé: " + id));

        if (transfert.getStatut() == StatutTransfert.TRANSFERE) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT, "Transfert déjà exécuté");
        }
        if (transfert.getStatut() == StatutTransfert.ANNULEE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Demande annulée par l'entreprise");
        }
        if (transfert.getStatut() == StatutTransfert.REJETE) {
            return toDto(transfert);
        }

        transfert.setStatut(StatutTransfert.REJETE);
        transfert = repository.save(transfert);
        TransfertCreditDto result = toDto(transfert);
        auditService.log(AuditAction.UPDATE, "TransfertCredit", String.valueOf(transfert.getId()), result);
        workflowNotificationHelper.transfert(transfert, WorkflowEventCode.TRANSFERT_REJETE, user);
        return result;
    }

    private TransfertCreditDto toDto(TransfertCredit t) {
        if (t == null) {
            return null;
        }
        CertificatCredit c = t.getCertificatCredit();
        Long certId = c != null ? c.getId() : null;
        String certNumero = c != null ? c.getNumero() : null;
        Long entrepriseSourceId = c != null && c.getEntreprise() != null ? c.getEntreprise().getId() : null;

        return TransfertCreditDto.builder()
                .id(t.getId())
                .reference(t.getReference())
                .dateDemande(t.getDateDemande())
                .certificatCreditId(certId)
                .certificatNumero(certNumero)
                .certificatReference(c != null ? c.getReference() : null)
                .entrepriseSourceId(entrepriseSourceId)
                .montant(t.getMontant())
                .operationsDouaneCloturees(t.getOperationsDouaneCloturees())
                .statut(t.getStatut())
                .build();
    }
}
