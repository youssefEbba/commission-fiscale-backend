package mr.gov.finances.sgci.service.utilisation;

import mr.gov.finances.sgci.domain.document.OuvertureDocumentsPolicy;
import mr.gov.finances.sgci.domain.entity.NumerosJustificatifs;
import mr.gov.finances.sgci.web.dto.ModificationMontantsPresidentRequest;
import mr.gov.finances.sgci.domain.MontantsTexte;
import mr.gov.finances.sgci.web.exception.ApiErrorCode;
import mr.gov.finances.sgci.web.exception.ApiException;

import lombok.RequiredArgsConstructor;
import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.Entreprise;
import mr.gov.finances.sgci.domain.entity.LigneBulletinLiquidation;
import mr.gov.finances.sgci.domain.circuit.DelaiValidationDouane;
import mr.gov.finances.sgci.domain.entity.DocumentUtilisationCredit;
import mr.gov.finances.sgci.domain.entity.QuittanceDgi;
import mr.gov.finances.sgci.domain.entity.QuittanceTresor;
import mr.gov.finances.sgci.domain.entity.Utilisateur;
import mr.gov.finances.sgci.domain.entity.UtilisationCredit;
import mr.gov.finances.sgci.domain.entity.UtilisationDouaniere;
import mr.gov.finances.sgci.domain.entity.UtilisationTVAInterieure;
import mr.gov.finances.sgci.domain.enums.AffectationTaxe;
import mr.gov.finances.sgci.domain.enums.AuditAction;
import mr.gov.finances.sgci.domain.enums.NotificationType;
import mr.gov.finances.sgci.domain.enums.ProcessusDocument;
import mr.gov.finances.sgci.domain.enums.DecisionCorrectionType;
import mr.gov.finances.sgci.domain.enums.RejetTempStatus;
import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;
import mr.gov.finances.sgci.domain.enums.TypeDocument;
import mr.gov.finances.sgci.domain.enums.TypeAchat;
import mr.gov.finances.sgci.domain.enums.TvaDeductibleStockSource;
import mr.gov.finances.sgci.domain.enums.TypeUtilisation;
import mr.gov.finances.sgci.domain.modification.ChampDossier;
import mr.gov.finances.sgci.domain.modification.ModificationDossierPolicy;
import mr.gov.finances.sgci.domain.modification.Verdict;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.LigneBulletinLiquidationRepository;
import mr.gov.finances.sgci.repository.QuittanceDgiRepository;
import mr.gov.finances.sgci.repository.QuittanceTresorRepository;
import mr.gov.finances.sgci.repository.DecisionUtilisationCreditRepository;
import mr.gov.finances.sgci.repository.DocumentUtilisationCreditRepository;
import mr.gov.finances.sgci.repository.EntrepriseRepository;
import mr.gov.finances.sgci.repository.TvaDeductibleStockRepository;
import mr.gov.finances.sgci.repository.UtilisationCreditRepository;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.service.AuditService;
import mr.gov.finances.sgci.service.DocumentRequirementValidator;
import mr.gov.finances.sgci.service.DocumentUtilisationCreditService;
import mr.gov.finances.sgci.service.MinioService;
import mr.gov.finances.sgci.service.ReferenceSequenceGenerator;
import mr.gov.finances.sgci.service.SousTraitanceService;
import mr.gov.finances.sgci.service.UtilisationCreditEligibilityHelper;
import mr.gov.finances.sgci.service.WorkflowNotificationHelper;
import mr.gov.finances.sgci.service.document.VisibiliteDocumentService;
import mr.gov.finances.sgci.security.EffectiveIdentityService;
import mr.gov.finances.sgci.web.dto.AdminCorrectionUtilisationRequest;
import mr.gov.finances.sgci.web.dto.ApurerTVAInterieureRequest;
import mr.gov.finances.sgci.web.dto.CertificatUtilisationEmissionDto;
import mr.gov.finances.sgci.web.dto.CreateUtilisationCreditRequest;
import mr.gov.finances.sgci.web.dto.LigneBulletinDto;
import mr.gov.finances.sgci.web.dto.LiquiderUtilisationDouaneRequest;
import mr.gov.finances.sgci.web.dto.QuittanceDgiDto;
import mr.gov.finances.sgci.web.dto.QuittanceTresorDto;
import mr.gov.finances.sgci.web.dto.SaisirChequeRequest;
import mr.gov.finances.sgci.web.dto.SaisirQuittancesRequest;
import mr.gov.finances.sgci.web.dto.TvaDeductibleStockDto;
import mr.gov.finances.sgci.web.dto.UtilisationCreditDto;
import mr.gov.finances.sgci.workflow.UtilisationCreditWorkflow;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

@Component
@RequiredArgsConstructor
public class UtilisationCreditOperations {

    private static final String ATTENTE_VALIDATION_DOUANE = "Le bulletin attend la validation de la Douane "
            + "(48 heures au plus) : le Trésor prend le dossier en charge ensuite";

    private final UtilisationCreditRepository repository;
    private final VisibiliteDocumentService visibiliteDocumentService;
    private final CertificatCreditRepository certificatRepository;
    private final EntrepriseRepository entrepriseRepository;
    private final UtilisateurRepository utilisateurRepository;
    private final DocumentUtilisationCreditRepository documentUtilisationCreditRepository;
    private final DecisionUtilisationCreditRepository decisionUtilisationCreditRepository;
    private final LigneBulletinLiquidationRepository ligneBulletinRepository;
    private final QuittanceTresorRepository quittanceTresorRepository;
    private final QuittanceDgiRepository quittanceDgiRepository;
    private final SousTraitanceService sousTraitanceService;
    private final UtilisationCreditWorkflow workflow;
    private final AuditService auditService;
    private final WorkflowNotificationHelper workflowNotificationHelper;
    private final DocumentUtilisationCreditService documentService;
    private final DocumentRequirementValidator requirementValidator;
    private final MinioService minioService;
    private final ObjectMapper objectMapper;
    private final TvaDeductibleStockRepository tvaStockRepository;
    private final EffectiveIdentityService effectiveIdentityService;
    private final UtilisationCreditEligibilityHelper eligibilityHelper;
    private final ReferenceSequenceGenerator referenceSequenceGenerator;
    private final mr.gov.finances.sgci.service.NumerotationDossiersService numerotation;
    private final mr.gov.finances.sgci.domain.circuit.CircuitTresorActivation circuitTresorActivation;
    private final DelaiValidationDouane delaiValidationDouane;

    @Transactional(readOnly = true)
    public List<UtilisationCreditDto> findAll() {
        return repository.findAll().stream().map(this::toDto).collect(Collectors.toList());
    }

    /**
     * Liste filtrée selon le rôle : titulaire voit toutes les demandes sur ses certificats (dont sous-traitants) ;
     * sous-traitant voit uniquement ses propres demandes ; services (DGD, DGTCP, …) voient tout.
     *
     * @param demandeurSousTraitantOnly si {@code true} et rôle titulaire, ne garde que les demandes où
     *                                  {@link UtilisationCreditDto#getDemandeurEstSousTraitant()} est vrai.
     * @param sousTraitantEntrepriseId  si renseigné et rôle titulaire, ne garde que les demandes dont
     *                                  l'entreprise demandeuse est cette id et {@code demandeurEstSousTraitant}.
     */
    @Transactional(readOnly = true)
    public List<UtilisationCreditDto> findAllVisible(
            AuthenticatedUser auth,
            Boolean demandeurSousTraitantOnly,
            Long sousTraitantEntrepriseId
    ) {
        List<UtilisationCredit> rows = resolveVisibleEntities(auth);
        List<UtilisationCreditDto> dtos = rows.stream()
                .map(u -> appliquerVisibiliteDocuments(toDto(u), u, auth))
                .collect(Collectors.toList());
        if (auth != null && auth.getRole() == Role.ENTREPRISE && sousTraitantEntrepriseId != null) {
            dtos = dtos.stream()
                    .filter(d -> Boolean.TRUE.equals(d.getDemandeurEstSousTraitant())
                            && sousTraitantEntrepriseId.equals(d.getEntrepriseId()))
                    .collect(Collectors.toList());
        }
        if (Boolean.TRUE.equals(demandeurSousTraitantOnly) && auth != null && auth.getRole() == Role.ENTREPRISE) {
            return dtos.stream()
                    .filter(d -> Boolean.TRUE.equals(d.getDemandeurEstSousTraitant()))
                    .collect(Collectors.toList());
        }
        return dtos;
    }

    private List<UtilisationCredit> resolveVisibleEntities(AuthenticatedUser auth) {
        if (auth == null || auth.getUserId() == null) {
            return repository.findAll();
        }
        Utilisateur u = utilisateurRepository.findById(auth.getUserId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisateur non trouvé"));
        Role r = auth.getRole();
        if (r == Role.SOUS_TRAITANT) {
            Long entId = effectiveIdentityService.resolveEntrepriseId(auth, u);
            if (entId == null) {
                return List.of();
            }
            return repository.findByEntrepriseId(entId);
        }
        if (r == Role.ENTREPRISE) {
            Long entId = effectiveIdentityService.resolveEntrepriseId(auth, u);
            if (entId == null) {
                return List.of();
            }
            // Les utilisations de ses crédits, et celles qu'elle a déposées comme sous-traitante.
            List<UtilisationCredit> visibles = new java.util.ArrayList<>(repository.findByCertificatCredit_Entreprise_Id(entId));
            for (UtilisationCredit x : repository.findByEntrepriseId(entId)) {
                if (visibles.stream().noneMatch(v -> v.getId().equals(x.getId()))) {
                    visibles.add(x);
                }
            }
            return visibles;
        }
        if (r == Role.AUTORITE_CONTRACTANTE) {
            Long acId = effectiveIdentityService.resolveAutoriteContractanteId(auth, u);
            if (acId == null) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Aucune autorité contractante liée à l'utilisateur");
            }
            return repository.findAllByAutoriteContractanteId(acId);
        }
        if (r == Role.AUTORITE_UPM || r == Role.AUTORITE_UEP) {
            return repository.findAllByDelegueId(u.getId());
        }
        return repository.findAll();
    }

    @Transactional(readOnly = true)
    public UtilisationCreditDto findById(Long id, AuthenticatedUser user) {
        UtilisationCredit entity = repository.findById(id).orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisation de crédit non trouvée: " + id));
        if (user != null) {
            assertCanViewUtilisation(user, entity);
        }
        return appliquerVisibiliteDocuments(toDto(entity), entity, user);
    }

    @Transactional(readOnly = true)
    public List<UtilisationCreditDto> findByCertificatCreditId(Long certificatCreditId, AuthenticatedUser user) {
        CertificatCredit cert = certificatRepository.findById(certificatCreditId)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé"));
        if (user != null) {
            assertCanAccessCertificatUtilisations(user, cert);
        }
        return repository.findByCertificatCreditId(certificatCreditId).stream()
                .map(u -> appliquerVisibiliteDocuments(toDto(u), u, user))
                .collect(Collectors.toList());
    }

    private void assertCanViewUtilisation(AuthenticatedUser auth, UtilisationCredit u) {
        Utilisateur logged = utilisateurRepository.findById(auth.getUserId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisateur non trouvé"));
        Role r = auth.getRole();
        if (r == Role.AUTORITE_CONTRACTANTE || r == Role.AUTORITE_UPM || r == Role.AUTORITE_UEP) {
            assertAcOrDelegueCanAccessCertificat(auth, logged, u.getCertificatCredit());
            return;
        }
        if (r != Role.ENTREPRISE && r != Role.SOUS_TRAITANT) {
            return;
        }
        Long eid = effectiveIdentityService.resolveEntrepriseId(auth, logged);
        if (eid == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Aucune entreprise liée à l'utilisateur");
        }
        CertificatCredit cert = u.getCertificatCredit();
        Long titId = cert != null && cert.getEntreprise() != null ? cert.getEntreprise().getId() : null;
        if (r == Role.SOUS_TRAITANT) {
            if (u.getEntreprise() != null && u.getEntreprise().getId().equals(eid)) {
                return;
            }
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé: utilisation hors périmètre");
        }
        if (titId != null && titId.equals(eid)) {
            return;
        }
        if (u.getEntreprise() != null && u.getEntreprise().getId().equals(eid)) {
            return;
        }
        throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé: utilisation hors périmètre");
    }

    private void assertCanAccessCertificatUtilisations(AuthenticatedUser auth, CertificatCredit cert) {
        Utilisateur logged = utilisateurRepository.findById(auth.getUserId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisateur non trouvé"));
        Role r = auth.getRole();
        if (r == Role.AUTORITE_CONTRACTANTE || r == Role.AUTORITE_UPM || r == Role.AUTORITE_UEP) {
            assertAcOrDelegueCanAccessCertificat(auth, logged, cert);
            return;
        }
        if (r != Role.ENTREPRISE && r != Role.SOUS_TRAITANT) {
            return;
        }
        Long eid = effectiveIdentityService.resolveEntrepriseId(auth, logged);
        if (eid == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Aucune entreprise liée à l'utilisateur");
        }
        Long titId = cert.getEntreprise() != null ? cert.getEntreprise().getId() : null;
        if (r == Role.ENTREPRISE && titId != null && titId.equals(eid)) {
            return;
        }
        if (r == Role.SOUS_TRAITANT) {
            sousTraitanceService.assertSousTraitantEntrepriseAuthorizedOnCertificat(cert.getId(), eid);
            return;
        }
        // Le compte d'une entreprise sous-traitante est un compte « Entreprise » (recette, R19).
        if (r == Role.ENTREPRISE && sousTraitanceService.estSousTraitantAutorise(cert.getId(), eid)) {
            return;
        }
        throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé: certificat hors périmètre");
    }

    private void assertAcOrDelegueCanAccessCertificat(AuthenticatedUser auth, Utilisateur logged, CertificatCredit cert) {
        if (cert == null || cert.getId() == null) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé: certificat invalide");
        }
        if (auth.getRole() == Role.AUTORITE_CONTRACTANTE) {
            Long acId = effectiveIdentityService.resolveAutoriteContractanteId(auth, logged);
            if (acId == null) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Aucune autorité contractante liée à l'utilisateur");
            }
            boolean ok = certificatRepository.findById(cert.getId())
                    .map(c -> c.getDemandeCorrection() != null
                            && c.getDemandeCorrection().getAutoriteContractante() != null
                            && c.getDemandeCorrection().getAutoriteContractante().getId().equals(acId))
                    .orElse(false);
            if (!ok) {
                throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé: certificat hors périmètre");
            }
            return;
        }
        if (auth.getRole() == Role.AUTORITE_UPM || auth.getRole() == Role.AUTORITE_UEP) {
            if (!certificatRepository.existsAccessByDelegue(logged.getId(), cert.getId())) {
                throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé: certificat hors périmètre");
            }
        }
    }

    @Transactional(readOnly = true)
    public List<TvaDeductibleStockDto> findTvaStockByCertificat(Long certificatCreditId) {
        return tvaStockRepository.findByCertificatCreditIdOrderByDateCreationAsc(certificatCreditId)
                .stream()
                .map(this::toStockDto)
                .collect(Collectors.toList());
    }

    private TvaDeductibleStockDto toStockDto(mr.gov.finances.sgci.domain.entity.TvaDeductibleStock s) {
        BigDecimal initial = s.getMontantInitial() != null ? s.getMontantInitial() : BigDecimal.ZERO;
        BigDecimal restant = s.getMontantRestant() != null ? s.getMontantRestant() : BigDecimal.ZERO;
        String numeroDeclaration = s.getUtilisationDouane() != null
                ? s.getUtilisationDouane().getNumeroDeclaration() : null;
        TvaDeductibleStockSource source = s.getSource();
        if (source == null) {
            source = s.getUtilisationDouane() != null
                    ? TvaDeductibleStockSource.UTILISATION_DOUANE
                    : TvaDeductibleStockSource.TRANSFERT_CREDIT;
        }
        return TvaDeductibleStockDto.builder()
                .id(s.getId())
                .source(source)
                .utilisationDouaneId(s.getUtilisationDouane() != null ? s.getUtilisationDouane().getId() : null)
                .numeroDeclaration(numeroDeclaration)
                .montantInitial(initial)
                .montantRestant(restant)
                .montantConsomme(initial.subtract(restant))
                .dateCreation(s.getDateCreation())
                .epuise(restant.compareTo(BigDecimal.ZERO) == 0)
                .build();
    }

    @Transactional
    public UtilisationCreditDto create(CreateUtilisationCreditRequest request) {
        return create(request, null);
    }

    @Transactional
    public UtilisationCreditDto create(CreateUtilisationCreditRequest request, AuthenticatedUser user) {
        boolean brouillon = Boolean.TRUE.equals(request.getBrouillon());
        CertificatCredit certificat = certificatRepository.findById(request.getCertificatCreditId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé"));
        eligibilityHelper.assertCertificatEligible(certificat, request.getType());
        Entreprise entreprise = entrepriseRepository.findById(request.getEntrepriseId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Entreprise non trouvée"));

        // Contrôle d'accès création
        if (user != null && user.getRole() != null) {
            Utilisateur u = utilisateurRepository.findById(user.getUserId())
                    .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisateur non trouvé"));

            if (user.getRole() == Role.ENTREPRISE || user.getRole() == Role.SOUS_TRAITANT) {
                Long userEntrepriseId = effectiveIdentityService.resolveEntrepriseId(user, u);
                if (userEntrepriseId == null) {
                    throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Aucune entreprise liée à l'utilisateur");
                }
                if (!userEntrepriseId.equals(entreprise.getId())) {
                    throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Accès refusé: entreprise requête invalide");
                }
                if (certificat.getEntreprise() == null || certificat.getEntreprise().getId() == null) {
                    throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Certificat sans entreprise");
                }
                Long certificatEntrepriseId = certificat.getEntreprise().getId();
                if (!certificatEntrepriseId.equals(userEntrepriseId)) {
                    // Entreprise sous-traitante: doit être autorisée sur le certificat
                    sousTraitanceService.assertSousTraitantEntrepriseAuthorizedOnCertificat(certificat.getId(), userEntrepriseId);
                }
            }
        }

        UtilisationCredit entity;
        if (request.getType() == TypeUtilisation.DOUANIER) {
            UtilisationDouaniere d = new UtilisationDouaniere();
            mapBase(d, request, certificat, entreprise);
            List<String> declarations = NumerosJustificatifs.depuis(request.getNumerosDeclaration(), request.getNumeroDeclaration());
            assertDeclarationsNonDejaUtilisees(certificat, declarations, null);
            d.remplacerNumerosDeclaration(declarations);
            d.setNumeroBulletin(request.getNumeroBulletin());
            d.setDateDeclaration(request.getDateDeclaration());
            d.setEnregistreeSYDONIA(request.getEnregistreeSYDONIA());

            // Compute montant from lines total so the record has a value before liquidation
            if (d.getMontant() == null && request.getLignes() != null) {
                BigDecimal total = request.getLignes().stream()
                        .map(l -> l.getValeurTaxe() != null ? l.getValeurTaxe() : BigDecimal.ZERO)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
                d.setMontant(total.compareTo(BigDecimal.ZERO) > 0 ? total : null);
            }

            if (!brouillon) {
                assertLignesBulletinAffectationEntreprise(request.getLignes(), true);
                eligibilityHelper.assertSoldesDouaneProposes(certificat, request.getLignes());
            }
            // Save first to get the id, then attach lines
            entity = repository.save(d);
            attachLignes((UtilisationDouaniere) entity, request.getLignes());
            // entity already saved; no second save needed
        } else {
            UtilisationTVAInterieure t = new UtilisationTVAInterieure();
            mapBase(t, request, certificat, entreprise);
            List<String> factures = NumerosJustificatifs.depuis(request.getNumerosFacture(), request.getNumeroFacture());
            assertJustificatifNonDejaUtilise(certificat, request.getNumeroDecompte(), factures, null);
            t.setTypeAchat(resolveTypeAchat(request));
            t.remplacerNumerosFacture(factures);
            t.setDateFacture(request.getDateFacture());
            t.setMontantTVA(request.getMontantTVAInterieure());
            t.setNumeroDecompte(request.getNumeroDecompte());

            if (t.getMontant() == null) {
                t.setMontant(t.getMontantTVA());
            }
            entity = repository.save(t);
        }
        // Sans ses pièces obligatoires, l'utilisation reste en brouillon le temps du dépôt ; la
        // soumission les vérifie (anomalie A16). Le dossier partait chez la DGTCP et revenait bloqué.
        if (!brouillon && requirementValidator.exigeDesPiecesAuDepot(resolveProcessus(entity))) {
            brouillon = true;
            entity.setStatut(StatutUtilisation.BROUILLON);
            entity.setCircuitTresor(null);
            delaiValidationDouane.ouvrir(entity);
            entity = repository.save(entity);
        }
        // Déposée : elle prend son rang dans le crédit (UT 3/52/2026). Un brouillon le recevra à sa soumission.
        numerotation.numeroterUtilisation(entity);
        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.CREATE, "UtilisationCredit", String.valueOf(entity.getId()), result);
        if (!brouillon) {
            notifyUtilisationStatutChange(entity, StatutUtilisation.DEMANDEE, user);
        }
        return result;
    }

    /**
     * Suppression définitive d'un brouillon uniquement. Les utilisations soumises ne se suppriment pas ainsi.
     */
    @Transactional
    public void deleteBrouillon(Long id, AuthenticatedUser user) {
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisation de crédit non trouvée: " + id));
        assertCanViewUtilisation(user, entity);
        assertDeposantPeutModifierUtilisation(user, entity);
        if (entity.getStatut() != StatutUtilisation.BROUILLON) {
            throw ApiException.conflict(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Suppression réservée aux brouillons (statut actuel: " + entity.getStatut() + ")");
        }
        documentUtilisationCreditRepository.findByUtilisationCreditId(id).forEach(documentUtilisationCreditRepository::delete);
        decisionUtilisationCreditRepository.findByUtilisationCreditId(id).forEach(decisionUtilisationCreditRepository::delete);
        auditService.log(AuditAction.DELETE, "UtilisationCredit", String.valueOf(id), null);
        repository.delete(entity);
    }

    /**
     * Le contenu d'une demande n'est modifiable qu'avant instruction, ou pendant un rejet temporaire.
     *
     * <p>{@code INCOMPLETE} n'est posé que par un rejet temporaire, et la résolution le quitte vers
     * {@code A_RECONTROLER} : le cas « incomplète sans rejet ouvert » ne devrait pas exister. On le
     * vérifie quand même, pour que le refus nomme sa cause au lieu d'un message générique.
     *
     * <p>La table des statuts ouverts vit dans {@link ModificationDossierPolicy}, avec celles de la
     * demande de correction et du certificat. Les deux messages sont repris à l'identique.
     */
    private void assertUtilisationContentEditable(UtilisationCredit entity) {
        if (entity == null) {
            throw ApiException.conflict(ApiErrorCode.DEMANDE_NON_EDITABLE,
                    "Modification impossible : statut incompatible ou traitement déjà engagé");
        }
        // Le court-circuit garde le comportement d'origine : la requête de rejet temporaire ne part
        // que pour le seul statut où elle compte.
        boolean rejetOuvert = entity.getStatut() == StatutUtilisation.INCOMPLETE
                && aUnRejetTemporaireOuvert(entity.getId());
        Verdict verdict = ModificationDossierPolicy.utilisation(
                entity.getStatut(), rejetOuvert, ChampDossier.CONTENU_DECLARATIF);
        if (verdict.refuse()) {
            throw ApiException.conflict(ApiErrorCode.DEMANDE_NON_EDITABLE, verdict.raison());
        }
    }

    private boolean aUnRejetTemporaireOuvert(Long utilisationCreditId) {
        return decisionUtilisationCreditRepository.findByUtilisationCreditId(utilisationCreditId).stream()
                .anyMatch(d -> d.getDecision() == DecisionCorrectionType.REJET_TEMP
                        && d.getRejetTempStatus() == RejetTempStatus.OUVERT);
    }

    private void assertDeposantPeutModifierUtilisation(AuthenticatedUser auth, UtilisationCredit entity) {
        if (auth == null || auth.getUserId() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Authentification requise");
        }
        Utilisateur u = utilisateurRepository.findById(auth.getUserId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisateur non trouvé"));
        if (auth.getRole() != Role.ENTREPRISE && auth.getRole() != Role.SOUS_TRAITANT) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Seuls le titulaire ou le sous-traitant peuvent modifier cette demande");
        }
        Long myEnt = effectiveIdentityService.resolveEntrepriseId(auth, u);
        if (myEnt == null || entity.getEntreprise() == null
                || !myEnt.equals(entity.getEntreprise().getId())) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Entreprise non autorisée");
        }
    }

    @Transactional
    public UtilisationCreditDto soumettreBrouillon(Long id, AuthenticatedUser user) {
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisation de crédit non trouvée: " + id));
        assertCanViewUtilisation(user, entity);
        assertDeposantPeutModifierUtilisation(user, entity);
        if (entity.getStatut() != StatutUtilisation.BROUILLON) {
            throw ApiException.conflict(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Soumission réservée aux brouillons (statut: " + entity.getStatut() + ")");
        }
        CertificatCredit certificat = entity.getCertificatCredit();
        if (certificat == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Certificat manquant");
        }
        eligibilityHelper.assertCertificatEligible(certificat, entity.getType());
        if (entity.getType() == TypeUtilisation.DOUANIER) {
            UtilisationDouaniere douane = (UtilisationDouaniere) entity;
            List<LigneBulletinLiquidation> lignes = ligneBulletinRepository
                    .findByUtilisationDouaniere_IdOrderByTypeLigneAscIdAsc(douane.getId());
            assertLignesBulletinAffectationEntrepriseFromEntities(lignes, true);
            eligibilityHelper.assertSoldesDouaneProposesFromEntities(certificat, lignes);
        }
        // Le contrôle que la DGTCP appliquait au passage en vérification, appliqué dès la
        // soumission : le dossier ne part plus incomplet (anomalie A16).
        assertRequiredDocumentsPresent(entity);
        workflow.validateTransition(StatutUtilisation.BROUILLON, StatutUtilisation.DEMANDEE);
        entity.setStatut(StatutUtilisation.DEMANDEE);
        // Tout dépôt suit désormais le circuit « Trésor » ; seuls les dossiers déjà déposés gardent l'ancien.
        entity.setCircuitTresor(circuitTresorActivation.marqueurDepot());
        // La Douane a 48 heures, à compter du dépôt, pour valider le bulletin.
        delaiValidationDouane.ouvrir(entity);
        // Déposée maintenant : la date du brouillon n'est pas celle du dépôt (récépissé, reporting).
        entity.setDateDemande(java.time.Instant.now());
        entity = repository.save(entity);
        numerotation.numeroterUtilisation(entity);
        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(id), result);
        notifyUtilisationStatutChange(entity, StatutUtilisation.DEMANDEE, user);
        return result;
    }

    @Transactional
    public UtilisationCreditDto update(Long id, CreateUtilisationCreditRequest request, AuthenticatedUser user) {
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisation de crédit non trouvée: " + id));
        assertCanViewUtilisation(user, entity);
        assertDeposantPeutModifierUtilisation(user, entity);
        assertUtilisationContentEditable(entity);
        if (!entity.getType().equals(request.getType())) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le type d'utilisation ne peut pas être modifié");
        }

        CertificatCredit certificat = certificatRepository.findById(request.getCertificatCreditId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé"));
        eligibilityHelper.assertCertificatEligible(certificat, request.getType());
        Entreprise entreprise = entrepriseRepository.findById(request.getEntrepriseId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Entreprise non trouvée"));

        if (user != null && user.getRole() != null) {
            Utilisateur u = utilisateurRepository.findById(user.getUserId())
                    .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisateur non trouvé"));
            if (user.getRole() == Role.ENTREPRISE || user.getRole() == Role.SOUS_TRAITANT) {
                Long userEntrepriseId = effectiveIdentityService.resolveEntrepriseId(user, u);
                if (userEntrepriseId == null) {
                    throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Aucune entreprise liée à l'utilisateur");
                }
                if (!userEntrepriseId.equals(entreprise.getId())) {
                    throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Accès refusé: entreprise requête invalide");
                }
                if (certificat.getEntreprise() == null || certificat.getEntreprise().getId() == null) {
                    throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Certificat sans entreprise");
                }
                Long certificatEntrepriseId = certificat.getEntreprise().getId();
                if (!certificatEntrepriseId.equals(userEntrepriseId)) {
                    sousTraitanceService.assertSousTraitantEntrepriseAuthorizedOnCertificat(certificat.getId(), userEntrepriseId);
                }
            }
        }

        entity.setCertificatCredit(certificat);
        entity.setEntreprise(entreprise);
        entity.setMontant(request.getMontant());

        if (entity instanceof UtilisationDouaniere d) {
            List<String> declarations = NumerosJustificatifs.depuis(request.getNumerosDeclaration(), request.getNumeroDeclaration());
            assertDeclarationsNonDejaUtilisees(certificat, declarations, d.getId());
            d.remplacerNumerosDeclaration(declarations);
            d.setNumeroBulletin(request.getNumeroBulletin());
            d.setDateDeclaration(request.getDateDeclaration());
            d.setEnregistreeSYDONIA(request.getEnregistreeSYDONIA());

            // Replace lines
            if (request.getLignes() != null) {
                if (entity.getStatut() == StatutUtilisation.DEMANDEE) {
                    assertLignesBulletinAffectationEntreprise(request.getLignes(), true);
                    eligibilityHelper.assertSoldesDouaneProposes(certificat, request.getLignes());
                }
                // Les lignes sont supprimées et recréées : l'annotation de la DGD disparaît avec
                // elles. Les agrégats calculés à partir des anciennes lignes survivraient, faux —
                // on les invalide, et c'est cela qui empêche le dossier d'avancer. Toutes les
                // portes en aval refusent déjà un dossier aux agrégats nuls : liquiderDouane exige
                // totalPrisEnCharge > 0, la transmission DGTCP exige CHEQUE_SAISI, et un nouveau
                // visa DGD recalcule tout. Aucun contrôle supplémentaire n'est nécessaire.
                boolean visaDejaPose = d.getTotalPrisEnCharge() != null;
                d.getLignes().clear();
                repository.save(d); // flush orphan removal before re-attaching
                attachLignes(d, request.getLignes());
                if (visaDejaPose) {
                    invaliderVisaEtCheque(d);
                }
                // Recompute montant from lines total
                if (d.getMontant() == null) {
                    BigDecimal total = request.getLignes().stream()
                            .map(l -> l.getValeurTaxe() != null ? l.getValeurTaxe() : BigDecimal.ZERO)
                            .reduce(BigDecimal.ZERO, BigDecimal::add);
                    d.setMontant(total.compareTo(BigDecimal.ZERO) > 0 ? total : null);
                }
            }
        } else if (entity instanceof UtilisationTVAInterieure t) {
            List<String> factures = NumerosJustificatifs.depuis(request.getNumerosFacture(), request.getNumeroFacture());
            assertJustificatifNonDejaUtilise(t.getCertificatCredit(), request.getNumeroDecompte(), factures, t.getId());
            t.setTypeAchat(resolveTypeAchat(request));
            t.remplacerNumerosFacture(factures);
            t.setDateFacture(request.getDateFacture());
            t.setMontantTVA(request.getMontantTVAInterieure());
            t.setNumeroDecompte(request.getNumeroDecompte());
            if (t.getMontant() == null) {
                t.setMontant(t.getMontantTVA());
            }
        }

        // Contenu modifié : la Douane dispose à nouveau de tout son délai sur ce qu'elle doit valider.
        delaiValidationDouane.ouvrir(entity);
        entity = repository.save(entity);
        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(id), result);
        return result;
    }

    /**
     * Correction administrateur (ADMIN_SI) d'informations d'une demande d'utilisation, à tout
     * moment quel que soit le statut. Patch partiel volontairement restreint (montant + champs
     * déclaratifs douaniers) : ne touche ni au certificat/entreprise liés, ni aux lignes de
     * bulletin déjà liquidées. Motif obligatoire, journalisée dans l'audit sous
     * {@link AuditAction#ADMIN_CORRECTION}.
     *
     * <p>Sur une TVA intérieure, le montant corrigé est aussi la TVA retenue au calcul (anomalie
     * A120) : voir {@link #corrigerMontantTvaInterieureAdmin}.
     */
    @Transactional
    public UtilisationCreditDto adminCorrectInfo(Long id, AdminCorrectionUtilisationRequest request, String motif, AuthenticatedUser user) {
        assertAdminOverride(user, motif);
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisation de crédit non trouvée: " + id));

        if (request.getMontant() != null) {
            if (entity instanceof UtilisationTVAInterieure t) {
                corrigerMontantTvaInterieureAdmin(t, request.getMontant());
            } else {
                entity.setMontant(request.getMontant());
            }
        }
        if (entity instanceof UtilisationDouaniere d) {
            if (request.getNumerosDeclaration() != null || request.getNumeroDeclaration() != null) {
                List<String> declarations = NumerosJustificatifs.depuis(request.getNumerosDeclaration(), request.getNumeroDeclaration());
                assertDeclarationsNonDejaUtilisees(d.getCertificatCredit(), declarations, d.getId());
                d.remplacerNumerosDeclaration(declarations);
            }
            if (request.getNumeroBulletin() != null) {
                d.setNumeroBulletin(request.getNumeroBulletin());
            }
            if (request.getDateDeclaration() != null) {
                d.setDateDeclaration(request.getDateDeclaration());
            }
        }

        entity = repository.save(entity);
        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.ADMIN_CORRECTION, "UtilisationCredit", String.valueOf(id), result, motif);
        return result;
    }

    /**
     * Anomalie A120 : la correction ne changeait que le montant affiché, et l'apurement comme le
     * recalcul retiraient toujours l'ancienne TVA du crédit intérieur.
     *
     * <p>Le montant corrigé devient la TVA retenue. Avant le débit, l'apurement l'utilisera. Après
     * le débit, la TVA est réimputée par la règle de l'apurement depuis le solde d'avant cette
     * utilisation, et le crédit est ajusté de l'écart — comme la correction du Président. Un
     * certificat d'utilisation déjà émis n'est pas régénéré.
     */
    private void corrigerMontantTvaInterieureAdmin(UtilisationTVAInterieure t, BigDecimal nouvelleTva) {
        if (!t.creditDebite()) {
            t.setMontant(nouvelleTva);
            t.setMontantTVA(nouvelleTva);
            return;
        }
        if (t.getSoldeTVAAvant() == null || t.getSoldeTVAApres() == null) {
            throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Cette utilisation est débitée sans solde avant et après enregistré : le montant ne peut pas "
                            + "être recalculé. Corrigez le solde du crédit par la correction administrateur du crédit.");
        }
        CertificatCredit certificat = certificatRepository.findById(t.getCertificatCredit().getId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé"));
        reimputerTvaInterieureDebitee(t, certificat, nouvelleTva);
        t.setMontant(nouvelleTva);
        certificatRepository.save(certificat);
    }

    /**
     * Réimpute la TVA d'une utilisation intérieure déjà débitée, depuis le solde d'avant cette
     * utilisation, et ajuste le solde intérieur du crédit de l'écart. Refuse un solde négatif.
     */
    private static void reimputerTvaInterieureDebitee(UtilisationTVAInterieure t, CertificatCredit certificat,
                                                      BigDecimal nouvelleTva) {
        ImputationTva imputation = imputerTva(nz(t.getSoldeTVAAvant()), nouvelleTva);
        BigDecimal nouveauSoldeCredit = nz(certificat.getSoldeTVA()).add(imputation.soldeApres()).subtract(nz(t.getSoldeTVAApres()));
        if (nouveauSoldeCredit.signum() < 0) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Solde TVA du crédit insuffisant pour cette correction (il deviendrait "
                            + MontantsTexte.mru(nouveauSoldeCredit) + ")");
        }
        t.setMontantTVA(nouvelleTva);
        appliquerImputationTva(t, imputation);
        certificat.setSoldeTVA(nouveauSoldeCredit);
    }

    private void assertAdminOverride(AuthenticatedUser user, String motif) {
        if (user == null || user.getRole() != Role.ADMIN_SI) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Correction administrateur réservée à l'administrateur système");
        }
        if (motif == null || motif.isBlank()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le motif de la correction administrateur est obligatoire");
        }
    }

    /**
     * Notifie les acteurs concernés selon le statut (entreprise titulaire, commission relais via entreprise, services).
     */
    /**
     * Dépôt de la quittance DGI sur une utilisation de TVA intérieure validée.
     *
     * <p>Étape intercalée entre la validation DGTCP et l'apurement : elle atteste le paiement
     * effectif de la TVA. Le dépôt est idempotent — un second appel remplace la quittance
     * précédente plutôt que d'en créer une seconde.
     *
     * <p>Le justificatif est stocké avant tout changement de statut : si le stockage est
     * indisponible, l'appel échoue en 503 et le dossier reste intact.
     */
    @Transactional(rollbackFor = Exception.class)
    public UtilisationCreditDto deposerQuittanceDgi(Long id, String numeroQuittance, Instant dateQuittance,
                                                    BigDecimal montant, MultipartFile file,
                                                    AuthenticatedUser user) throws IOException {
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisation non trouvée: " + id));
        if (!(entity instanceof UtilisationTVAInterieure)) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Cette utilisation n'est pas de type TVA intérieure");
        }
        Role role = user != null ? user.getRole() : null;
        Role saisissant = entity.circuitTresor() ? Role.DGTCP : Role.DGI;
        if (role != saisissant && role != Role.ADMIN_SI) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, entity.circuitTresor()
                    ? "La quittance DGI est saisie par la DGTCP, après le visa de la DGI"
                    : "Seule la DGI peut déposer la quittance de TVA intérieure");
        }

        StatutUtilisation actuel = entity.getStatut();
        boolean remplacement = actuel == StatutUtilisation.QUITTANCE_DGI_ENREGISTREE;
        // La quittance suit la validation par la DGTCP ; le certificat viendra après l'apurement.
        // Un dossier engagé sous l'ancien ordre la reçoit, lui, après son certificat.
        boolean ancienOrdre = actuel == StatutUtilisation.CERTIFICAT_EMIS && !entity.creditDebite();
        // Circuit « Trésor » : la DGI vise la liquidation de TVA avant la quittance, donc avant
        // l'apurement (note de service du 23/12/2026, P6).
        if (entity.circuitTresor() && actuel == StatutUtilisation.VALIDEE) {
            throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.VISA_PREALABLE_MANQUANT,
                    "Le visa de la DGI sur la liquidation de TVA est requis avant la quittance et l'apurement.");
        }
        boolean viseParDgi = entity.circuitTresor() && actuel == StatutUtilisation.VISE;
        if (actuel != StatutUtilisation.VALIDEE && !viseParDgi && !ancienOrdre && !remplacement) {
            throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.STATUT_INCOMPATIBLE,
                    "La quittance DGI suppose l'utilisation validée par la DGTCP. Statut actuel : " + actuel);
        }

        if (numeroQuittance == null || numeroQuittance.isBlank()) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED, "Le numéro de quittance est obligatoire");
        }
        if (dateQuittance != null && dateQuittance.isAfter(Instant.now())) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "La date de quittance ne peut pas être dans le futur");
        }
        if (montant == null || montant.compareTo(BigDecimal.ZERO) <= 0) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Le montant de la quittance doit être strictement positif");
        }

        QuittanceDgi quittance = quittanceDgiRepository.findByUtilisationCreditId(id).orElse(null);
        boolean fichierFourni = file != null && !file.isEmpty();
        if (!fichierFourni && quittance == null) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Le justificatif de la quittance est obligatoire au premier dépôt");
        }
        if (fichierFourni) {
            assertJustificatifAccepte(file);
        }

        if (quittance == null) {
            quittance = QuittanceDgi.builder().utilisationCredit(entity).build();
        }
        quittance.setNumeroQuittance(numeroQuittance.trim());
        quittance.setDateQuittance(dateQuittance != null ? dateQuittance : Instant.now());
        quittance.setMontant(montant);
        quittance.setDeposeePar(user != null ? user.getUsername() : null);
        quittance.setDateDepot(Instant.now());

        if (fichierFourni) {
            // Stockage d'abord : une indisponibilité doit laisser le dossier tel quel.
            String chemin = minioService.uploadFile(file);
            String nom = file.getOriginalFilename() != null ? file.getOriginalFilename() : file.getName();
            documentUtilisationCreditRepository
                    .findByUtilisationCreditIdAndCodeDocumentAndActifTrue(id, "QUITTANCE_DGI")
                    .ifPresent(precedent -> {
                        precedent.setActif(false);
                        documentUtilisationCreditRepository.save(precedent);
                    });
            DocumentUtilisationCredit doc = documentUtilisationCreditRepository.save(
                    DocumentUtilisationCredit.builder()
                            .codeDocument("QUITTANCE_DGI")
                            .nomFichier(nom)
                            .chemin(chemin)
                            .dateUpload(Instant.now())
                            .taille(file.getSize())
                            .version(1)
                            .actif(true)
                            .utilisationCredit(entity)
                            .build());
            quittance.setDocumentChemin(chemin);
            quittance.setDocumentNomFichier(nom);
            quittance.setDocumentId(doc.getId());
        }
        quittanceDgiRepository.save(quittance);

        if (!remplacement) {
            workflow.validateTransition(actuel, StatutUtilisation.QUITTANCE_DGI_ENREGISTREE);
        }
        entity.setStatut(StatutUtilisation.QUITTANCE_DGI_ENREGISTREE);
        entity = repository.save(entity);

        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(id), result);
        notifyUtilisationStatutChange(entity, StatutUtilisation.QUITTANCE_DGI_ENREGISTREE, user);
        return result;
    }

    /**
     * Le chèque ne se saisit qu'une fois le bulletin visé par la DGD.
     *
     * <p>Les dossiers antérieurs à l'introduction du statut {@code VISE} sont restés en
     * {@code EN_CONTROLE_DGD} : ils sont acceptés si un visa DGD figure bien dans leurs décisions,
     * pour ne pas bloquer un dossier légitimement instruit avant la correction.
     */
    private void assertChequeSaisissable(UtilisationCredit entity) {
        StatutUtilisation actuel = entity.getStatut();
        if (actuel == StatutUtilisation.VISE) {
            return;
        }
        if (actuel == StatutUtilisation.EN_CONTROLE_DGD) {
            boolean visaDgd = decisionUtilisationCreditRepository
                    .existsByUtilisationCreditIdAndRoleAndDecision(
                            entity.getId(), Role.DGD, DecisionCorrectionType.VISA);
            if (visaDgd) {
                return;
            }
            throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.VISA_PREALABLE_MANQUANT,
                    "Le bulletin doit d'abord être visé par la DGD avant la saisie du chèque.");
        }
        throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.STATUT_INCOMPATIBLE,
                "La saisie du chèque suppose un bulletin visé par la DGD. Statut actuel : " + actuel);
    }

    /** PDF, PNG ou JPG uniquement : le justificatif est destiné à être relu et archivé. */
    private void assertJustificatifAccepte(MultipartFile file) {
        String nom = file.getOriginalFilename() != null ? file.getOriginalFilename().toLowerCase() : "";
        boolean extensionOk = nom.endsWith(".pdf") || nom.endsWith(".png")
                || nom.endsWith(".jpg") || nom.endsWith(".jpeg");
        if (!extensionOk) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Justificatif refusé : formats acceptés PDF, PNG ou JPG");
        }
    }

    private static QuittanceDgiDto toQuittanceDgiDto(QuittanceDgi q) {
        return QuittanceDgiDto.builder()
                .id(q.getId())
                .numeroQuittance(q.getNumeroQuittance())
                .dateQuittance(q.getDateQuittance())
                .montant(q.getMontant())
                .documentChemin(q.getDocumentChemin())
                .documentNomFichier(q.getDocumentNomFichier())
                .documentId(q.getDocumentId())
                .deposeePar(q.getDeposeePar())
                .dateDepot(q.getDateDepot())
                .build();
    }

    private void notifyUtilisationStatutChange(UtilisationCredit utilisation, StatutUtilisation statut, AuthenticatedUser actor) {
        workflowNotificationHelper.utilisationStatut(utilisation, statut.name(), actor, null);
    }

    @Transactional
    public UtilisationCreditDto apurerTVAInterieure(Long id, ApurerTVAInterieureRequest request, AuthenticatedUser user) {
        UtilisationCredit entity = repository.findById(id).orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisation de crédit non trouvée: " + id));
        if (!(entity instanceof UtilisationTVAInterieure t)) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Cette utilisation n'est pas de type TVA intérieure");
        }
        // La quittance DGI atteste le paiement : sans elle, le solde de TVA ne doit pas bouger.
        if (entity.getStatut() != StatutUtilisation.QUITTANCE_DGI_ENREGISTREE) {
            throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.QUITTANCE_DGI_MANQUANTE,
                    "L'apurement suppose la quittance DGI enregistrée. Statut actuel : " + entity.getStatut());
        }
        workflow.validateTransition(entity.getStatut(), StatutUtilisation.APUREE);
        assertActorCanTransition(entity, StatutUtilisation.APUREE, user);
        assertRequiredDocumentsPresent(entity);

        BigDecimal tvaCollectee = t.getMontantTVA() != null ? t.getMontantTVA() : BigDecimal.ZERO;
        if (tvaCollectee.compareTo(BigDecimal.ZERO) < 0) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Montant TVA collectée invalide (doit être >= 0)");
        }

        CertificatCredit certificat = t.getCertificatCredit();
        if (certificat == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Certificat manquant");
        }

        // Méthode de l'ancienne application, validée par la Commission : toute TVA intérieure, de
        // décompte ou d'achat local, est retirée directement du crédit intérieur (TVA nette à
        // payer). Plus aucune TVA déductible n'est soustraite : la TVA payée en douane a déjà été
        // retirée du solde de TVA du cordon. Une TVA déductible envoyée par la requête est ignorée.
        BigDecimal soldeAvant = certificat.getSoldeTVA() != null ? certificat.getSoldeTVA() : BigDecimal.ZERO;

        t.setSoldeTVAAvant(soldeAvant);
        ImputationTva imputation = imputerTva(soldeAvant, tvaCollectee);
        appliquerImputationTva(t, imputation);

        certificat.setSoldeTVA(imputation.soldeApres());
        certificatRepository.save(certificat);

        t.setStatut(StatutUtilisation.APUREE);
        t.setDateLiquidation(Instant.now());
        // Le certificat d'utilisation n'est PAS numéroté ici : l'apurement est le calcul de la
        // DGTCP, l'émission est l'acte du Président (emettreCertificatUtilisation). On marque en
        // revanche le dossier comme soumis à cette émission, ce qui le distingue des dossiers
        // historiques et rend le rattrapage au démarrage auto-limité.
        t.setEmissionCertificatRequise(Boolean.TRUE);

        entity = repository.save(t);
        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(id), result);
        notifyUtilisationStatutChange(entity, StatutUtilisation.APUREE, user);
        return result;
    }

    /** Résultat de l'imputation d'une TVA intérieure sur le crédit, à partir du solde avant. */
    private record ImputationTva(BigDecimal tvaNette, BigDecimal creditUtilise, BigDecimal paiementEntreprise,
                                 BigDecimal report, BigDecimal soldeApres) {
    }

    /**
     * La règle de l'apurement, seule source du calcul : la TVA est retirée telle quelle du crédit
     * intérieur ; si le solde ne suffit pas, il est utilisé jusqu'à zéro et l'entreprise paie le
     * reste. Voir {@link ImputationTvaInterieure}.
     */
    private static ImputationTva imputerTva(BigDecimal soldeAvant, BigDecimal tvaCollectee) {
        ImputationTvaInterieure i = ImputationTvaInterieure.imputer(soldeAvant, tvaCollectee);
        return new ImputationTva(i.tvaNette(), i.creditUtilise(), i.paiementEntreprise(), BigDecimal.ZERO, i.soldeApres());
    }

    private static void appliquerImputationTva(UtilisationTVAInterieure t, ImputationTva i) {
        t.setTvaDeductibleUtilisee(BigDecimal.ZERO);
        t.setTvaNette(i.tvaNette());
        t.setCreditInterieurUtilise(i.creditUtilise());
        t.setPaiementEntreprise(i.paiementEntreprise());
        t.setReportANouveau(i.report());
        t.setSoldeTVAApres(i.soldeApres());
    }

    /**
     * Correction des montants par le Président, avant l'émission du certificat d'utilisation.
     *
     * <p>Le crédit est déjà débité : chaque écart est rendu au crédit (ou repris) pour que les soldes
     * restent justes. En douane, le Président ne peut que réduire le montant imputé — la part à payer
     * a déjà été encaissée par le Trésor, le chèque reste tel quel. En TVA intérieure, le montant de
     * TVA se corrige librement et le résultat est recalculé par la règle de l'apurement.
     *
     * <p>Le montant imputé d'origine est conservé ({@code montantImputeAvantModification}) pour la
     * mention du certificat. L'ADMIN_SI peut se substituer au Président.
     */
    @Transactional
    public UtilisationCreditDto modifierMontantsPresident(Long id, ModificationMontantsPresidentRequest request,
                                                          AuthenticatedUser user) {
        Role role = user != null ? user.getRole() : null;
        if (role != Role.PRESIDENT && role != Role.ADMIN_SI) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "La correction des montants avant le certificat revient au Président");
        }
        String motif = request != null && request.getMotif() != null ? request.getMotif().trim() : "";
        if (motif.isEmpty()) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED, "Le motif de la correction est obligatoire");
        }
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisation non trouvée: " + id));
        if (entity.getStatut() != StatutUtilisation.TRANSMISE_AU_PRESIDENT || !entity.creditDebite()) {
            throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.STATUT_INCOMPATIBLE,
                    "Les montants se corrigent sur un dossier débité et transmis au Président, avant le certificat. "
                            + "Statut actuel : " + entity.getStatut());
        }
        CertificatCredit certificat = certificatRepository.findById(entity.getCertificatCredit().getId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé"));

        Map<String, Object> avant = new HashMap<>();
        Map<String, Object> apres = new HashMap<>();
        BigDecimal imputeAvant;
        if (entity instanceof UtilisationDouaniere d) {
            imputeAvant = corrigerDouane(d, certificat, request, avant, apres);
        } else if (entity instanceof UtilisationTVAInterieure t) {
            imputeAvant = corrigerTvaInterieure(t, certificat, request, avant, apres);
        } else {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Type d'utilisation inconnu");
        }
        certificatRepository.save(certificat);
        if (entity.getMontantImputeAvantModification() == null) {
            entity.setMontantImputeAvantModification(imputeAvant);
        }
        entity.setMotifModificationPresident(motif);
        entity.setDateModificationPresident(Instant.now());
        entity = repository.save(entity);

        Map<String, Object> trace = new HashMap<>();
        trace.put("avant", avant);
        trace.put("apres", apres);
        trace.put("role", role.name());
        auditService.log(role == Role.ADMIN_SI ? AuditAction.ADMIN_CORRECTION : AuditAction.UPDATE,
                "UtilisationCredit", String.valueOf(id), trace, motif);
        return toDto(entity);
    }

    /** Douane : réduction seulement ; rend les droits au solde cordon et la TVA au quota et au stock. */
    private BigDecimal corrigerDouane(UtilisationDouaniere d, CertificatCredit certificat,
                                      ModificationMontantsPresidentRequest r,
                                      Map<String, Object> avant, Map<String, Object> apres) {
        BigDecimal total = nz(d.getTotalPrisEnCharge());
        BigDecimal tva = nz(d.getMontantTVA());
        BigDecimal droits = total.subtract(tva);
        BigDecimal nouveauxDroits = r.getDroitsImputes() != null ? r.getDroitsImputes() : droits;
        BigDecimal nouvelleTva = r.getTvaImputee() != null ? r.getTvaImputee() : tva;
        if (nouveauxDroits.signum() < 0 || nouvelleTva.signum() < 0) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED, "Les montants ne peuvent pas être négatifs");
        }
        if (nouveauxDroits.compareTo(droits) > 0 || nouvelleTva.compareTo(tva) > 0) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "En douane, le montant imputé ne peut qu'être réduit : la part à payer est déjà encaissée "
                            + "(droits ≤ " + MontantsTexte.mru(droits) + ", TVA ≤ " + MontantsTexte.mru(tva) + ")");
        }
        BigDecimal droitsRendus = droits.subtract(nouveauxDroits);
        BigDecimal tvaRendue = tva.subtract(nouvelleTva);
        if (tvaRendue.signum() > 0) {
            // La TVA rendue revient au solde de TVA du cordon, d'où la liquidation l'avait retirée.
            certificat.setTvaImportationDouane(nz(certificat.getTvaImportationDouane()).add(tvaRendue));
        }
        if (droitsRendus.signum() > 0) {
            certificat.setSoldeCordon(nz(certificat.getSoldeCordon()).add(droitsRendus));
            d.setSoldeCordonApres(nz(d.getSoldeCordonApres()).add(droitsRendus));
        }
        avant.put("droitsImputes", droits);
        avant.put("tvaImputee", tva);
        apres.put("droitsImputes", nouveauxDroits);
        apres.put("tvaImputee", nouvelleTva);
        BigDecimal nouveauTotal = nouveauxDroits.add(nouvelleTva);
        d.setMontantTVA(nouvelleTva);
        d.setTotalPrisEnCharge(nouveauTotal);
        d.setMontant(nouveauTotal);
        return total;
    }

    /**
     * TVA intérieure : la TVA corrigée est réimputée par la règle de l'apurement, depuis le solde
     * d'avant cette utilisation ; le crédit est ajusté de l'écart. Il n'y a plus de TVA déductible
     * à corriger : une valeur non nulle est refusée.
     */
    private BigDecimal corrigerTvaInterieure(UtilisationTVAInterieure t, CertificatCredit certificat,
                                             ModificationMontantsPresidentRequest r,
                                             Map<String, Object> avant, Map<String, Object> apres) {
        if (r.getTvaDeductibleUtilisee() != null && r.getTvaDeductibleUtilisee().signum() != 0) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "La TVA intérieure est retirée directement du crédit intérieur : aucune TVA déductible "
                            + "n'est plus soustraite. Corrigez seulement le montant de TVA.");
        }
        BigDecimal collectee = nz(t.getMontantTVA());
        BigDecimal nouvelleCollectee = r.getMontantTVA() != null ? r.getMontantTVA() : collectee;
        if (nouvelleCollectee.signum() < 0) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED, "Les montants ne peuvent pas être négatifs");
        }
        BigDecimal imputeAvant = nz(t.getCreditInterieurUtilise());
        boolean montantSuitLaTva = t.getMontant() != null && t.getMontant().compareTo(collectee) == 0;
        reimputerTvaInterieureDebitee(t, certificat, nouvelleCollectee);
        avant.put("montantTVA", collectee);
        avant.put("creditInterieurUtilise", imputeAvant);
        apres.put("montantTVA", nouvelleCollectee);
        apres.put("creditInterieurUtilise", t.getCreditInterieurUtilise());
        if (montantSuitLaTva) {
            t.setMontant(nouvelleCollectee);
        }
        return imputeAvant;
    }

    private static BigDecimal nz(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }

    private void assertRequiredDocumentsPresent(UtilisationCredit utilisation) {
        ProcessusDocument processus = resolveProcessus(utilisation);
        List<String> presentTypes = documentService.findActiveDocumentTypes(utilisation.getId());

        // Base: contraintes déclaratives via DocumentRequirement
        requirementValidator.assertRequiredDocumentsPresent(processus, presentTypes);

        // Complément: règles conditionnelles TVA intérieure (achat local vs décompte)
        if (utilisation.getType() == TypeUtilisation.TVA_INTERIEURE && utilisation instanceof UtilisationTVAInterieure t) {
            Set<String> present = Set.copyOf(presentTypes);
            TypeAchat typeAchat = t.getTypeAchat();
            if (typeAchat == TypeAchat.ACHAT_LOCAL) {
                if (!present.contains("FACTURE") || !present.contains("DECLARATION_TVA")) {
                    throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                            "Documents obligatoires manquants (Achat local): "
                            + (present.contains("FACTURE") ? "" : "FACTURE ")
                            + (present.contains("DECLARATION_TVA") ? "" : "DECLARATION_TVA"));
                }
            } else if (typeAchat == TypeAchat.DECOMPTE) {
                if (!present.contains("DECOMPTE")) {
                    throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Document obligatoire manquant (Décompte): DECOMPTE");
                }
            }
        }
    }

    /**
     * Refuse de consommer deux fois le même justificatif sur un même crédit.
     *
     * <p>Sans ce contrôle, une facture ou un décompte déjà imputé pouvait servir à une seconde
     * demande et consommer le crédit une fois de plus. La comparaison ignore la casse et les
     * espaces de bordure, et laisse de côté les demandes rejetées, dont le justificatif redevient
     * légitimement disponible.
     *
     * @param exclureId identifiant de la demande en cours de modification, à ne pas comparer à elle-même
     */
    private void assertJustificatifNonDejaUtilise(CertificatCredit certificat, String numeroDecompte,
                                                  List<String> numerosFacture, Long exclureId) {
        if (certificat == null || certificat.getId() == null) {
            return;
        }
        String decompte = normaliserJustificatif(numeroDecompte);
        java.util.Set<String> factures = normaliserJustificatifs(numerosFacture);
        if (decompte == null && factures.isEmpty()) {
            return;
        }
        for (UtilisationCredit autre : repository.findByCertificatCreditId(certificat.getId())) {
            if (!(autre instanceof UtilisationTVAInterieure t)) {
                continue;
            }
            if (exclureId != null && exclureId.equals(t.getId())) {
                continue;
            }
            if (t.getStatut() == StatutUtilisation.REJETEE) {
                continue;
            }
            String autreDecompte = normaliserJustificatif(t.getNumeroDecompte());
            if (decompte != null && decompte.equals(autreDecompte)) {
                throw conflitJustificatif("décompte", t.getNumeroDecompte(), t);
            }
            for (String autreFacture : t.numerosFactureEffectifs()) {
                if (factures.contains(normaliserJustificatif(autreFacture))) {
                    throw conflitJustificatif("facture", autreFacture, t);
                }
            }
        }
    }

    /**
     * Le même contrôle pour les déclarations en douane : une déclaration déjà imputée sur ce crédit
     * ne peut pas servir à une seconde demande. Les utilisations reprises de l'archive sont écartées
     * (leur « numéro » est le libellé de l'ancien relevé), comme les demandes rejetées.
     */
    private void assertDeclarationsNonDejaUtilisees(CertificatCredit certificat, List<String> numeros, Long exclureId) {
        java.util.Set<String> declarations = normaliserJustificatifs(numeros);
        if (certificat == null || certificat.getId() == null || declarations.isEmpty()) {
            return;
        }
        for (UtilisationCredit autre : repository.findByCertificatCreditId(certificat.getId())) {
            if (!(autre instanceof UtilisationDouaniere d)
                    || (exclureId != null && exclureId.equals(d.getId()))
                    || d.getStatut() == StatutUtilisation.REJETEE
                    || d.getOrigineArchiveLibelle() != null) {
                continue;
            }
            for (String autreNumero : d.numerosDeclarationEffectifs()) {
                if (declarations.contains(normaliserJustificatif(autreNumero))) {
                    throw conflitJustificatif("déclaration", autreNumero, d);
                }
            }
        }
    }

    private static java.util.Set<String> normaliserJustificatifs(List<String> valeurs) {
        java.util.Set<String> out = new java.util.HashSet<>();
        if (valeurs != null) {
            for (String v : valeurs) {
                String n = normaliserJustificatif(v);
                if (n != null) {
                    out.add(n);
                }
            }
        }
        return out;
    }

    private static String normaliserJustificatif(String valeur) {
        if (valeur == null) {
            return null;
        }
        String nettoye = valeur.trim();
        return nettoye.isEmpty() ? null : nettoye.toUpperCase();
    }

    private ApiException conflitJustificatif(String libelle, String valeur, UtilisationCredit autre) {
        String reference = autre.getReference() != null ? autre.getReference() : String.valueOf(autre.getId());
        return new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.JUSTIFICATIF_DEJA_UTILISE,
                "Le numéro de " + libelle + " « " + valeur + " » est déjà utilisé sur ce crédit "
                        + "par la demande " + reference + " (statut " + autre.getStatut() + ").");
    }

    private TypeAchat resolveTypeAchat(CreateUtilisationCreditRequest request) {
        if (request == null) {
            return null;
        }
        if (request.getTypeAchat() != null) {
            return request.getTypeAchat();
        }
        String numeroDecompte = request.getNumeroDecompte();
        if (numeroDecompte != null && !numeroDecompte.trim().isEmpty()) {
            return TypeAchat.DECOMPTE;
        }
        return TypeAchat.ACHAT_LOCAL;
    }

    /** Persists the list of bulletin lines for a douanière utilisation. */
    /**
     * Remet le dossier à l'état d'avant visa après réécriture des lignes du bulletin.
     *
     * <p>Les agrégats ne sont pas « remis à zéro » mais à {@code null} : zéro serait un montant,
     * donc une affirmation fausse, là que {@code null} dit « pas encore calculé ». Le chèque suit,
     * puisque {@code totalAPayer} change : le montant déjà remis ne correspond plus à rien, et la
     * pièce est désactivée plutôt que supprimée, pour conserver la trace de ce qui avait été remis.
     */
    private void invaliderVisaEtCheque(UtilisationDouaniere d) {
        d.setTotalPrisEnCharge(null);
        d.setTotalAPayer(null);
        d.setMontantTVA(null);
        d.setMontantDroits(null);

        d.setBanqueNom(null);
        d.setNumeroCheque(null);
        d.setMontantCheque(null);
        d.setDateCheque(null);
        documentUtilisationCreditRepository
                .findByUtilisationCreditIdAndCodeDocumentAndActifTrue(d.getId(), "CHEQUE_CERTIFIE")
                .ifPresent(doc -> {
                    doc.setActif(false);
                    documentUtilisationCreditRepository.save(doc);
                });
    }

    private void attachLignes(UtilisationDouaniere d, List<CreateUtilisationCreditRequest.LigneBulletinRequest> ligneRequests) {
        if (ligneRequests == null || ligneRequests.isEmpty()) {
            return;
        }
        List<LigneBulletinLiquidation> lignes = ligneRequests.stream()
                .map(r -> LigneBulletinLiquidation.builder()
                        .codeTaxe(r.getCodeTaxe())
                        .denominationTaxe(r.getDenominationTaxe())
                        .typeLigne(r.getTypeLigne())
                        .valeurTaxe(r.getValeurTaxe())
                        .affectationEntreprise(r.getAffectation())
                        .utilisationDouaniere(d)
                        .build())
                .collect(Collectors.toList());
        ligneBulletinRepository.saveAll(lignes);
    }

    /**
     * À la soumission, chaque ligne avec montant &gt; 0 doit avoir une affectation entreprise (AU_CI / A_PAYER).
     */
    private void assertLignesBulletinAffectationEntreprise(
            List<CreateUtilisationCreditRequest.LigneBulletinRequest> ligneRequests, boolean strict) {
        if (ligneRequests == null || ligneRequests.isEmpty()) {
            if (strict) {
                throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                        "Le bulletin de liquidation doit contenir au moins une ligne");
            }
            return;
        }
        for (CreateUtilisationCreditRequest.LigneBulletinRequest r : ligneRequests) {
            BigDecimal val = r.getValeurTaxe() != null ? r.getValeurTaxe() : BigDecimal.ZERO;
            if (val.compareTo(BigDecimal.ZERO) > 0 && r.getAffectation() == null) {
                throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                        "Chaque ligne avec un montant doit indiquer AU_CI (cordon) ou A_PAYER pour la taxe "
                                + r.getCodeTaxe());
            }
        }
    }

    private void assertLignesBulletinAffectationEntrepriseFromEntities(
            List<LigneBulletinLiquidation> lignes, boolean strict) {
        if (lignes == null || lignes.isEmpty()) {
            if (strict) {
                throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                        "Le bulletin de liquidation doit contenir au moins une ligne");
            }
            return;
        }
        for (LigneBulletinLiquidation l : lignes) {
            BigDecimal val = l.getValeurTaxe() != null ? l.getValeurTaxe() : BigDecimal.ZERO;
            if (val.compareTo(BigDecimal.ZERO) > 0 && l.getAffectationEntreprise() == null) {
                throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                        "Chaque ligne avec un montant doit indiquer AU_CI (cordon) ou A_PAYER pour la taxe "
                                + l.getCodeTaxe());
            }
        }
    }

    private void mapBase(UtilisationCredit u, CreateUtilisationCreditRequest r, CertificatCredit c, Entreprise e) {
        u.setDateDemande(Instant.now());
        u.setReference(referenceSequenceGenerator.next(ReferenceSequenceGenerator.PREFIX_UTILISATION));
        u.setMontant(r.getMontant());
        boolean brouillon = Boolean.TRUE.equals(r.getBrouillon());
        u.setStatut(brouillon ? StatutUtilisation.BROUILLON : StatutUtilisation.DEMANDEE);
        // Déposée maintenant : le circuit « Trésor » s'applique. Un brouillon le recevra à sa soumission.
        u.setCircuitTresor(brouillon ? null : circuitTresorActivation.marqueurDepot());
        delaiValidationDouane.ouvrir(u);
        u.setCertificatCredit(c);
        u.setEntreprise(e);
    }

    /**
     * Étape DGD : annotation des lignes du bulletin (AU_CI / A_PAYER) + visa.
     * <p>
     * Le DGD valide ou modifie, pour chaque ligne, la proposition entreprise ({@code affectationEntreprise}) :
     * décision finale {@code affectation} (AU_CI / A_PAYER), correction éventuelle des montants,
     * upload du bulletin annoté. Si le DGD omet une décision sur une ligne, la proposition entreprise est retenue (validation).
     * Appelable aussi depuis EN_CONTROLE_DGD ou VISE pour ré-annotation. Aucune opération financière ici.
     * Statut résultant : {@link StatutUtilisation#VISE} — le contrôle est clos, la main passe à
     * l'entreprise pour la saisie du chèque.
     */
    @Transactional(rollbackFor = Exception.class)
    public UtilisationCreditDto visaDgd(Long id, String decisionsJson, MultipartFile file, AuthenticatedUser user) throws IOException {
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisation de crédit non trouvée: " + id));
        if (!(entity instanceof UtilisationDouaniere d)) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Cette utilisation n'est pas de type Douane");
        }

        workflow.validateTransition(entity.getStatut(), StatutUtilisation.VISE);
        assertActorCanTransition(entity, StatutUtilisation.VISE, user);

        // Le bulletin annoté matérialise la décision de la DGD : il est exigé au visa, et le
        // contrôle est posé ici pour qu'un fichier manquant n'engage aucune mutation.
        //
        // L'exemption n'est pas une facilité : le graphe autorise l'auto-transition VISE → VISE
        // pour permettre à la DGD de ré-annoter le bulletin tant que l'entreprise n'a pas payé.
        // Exiger le fichier inconditionnellement casserait cette ré-annotation.
        boolean bulletinDejaDepose = documentUtilisationCreditRepository
                .findByUtilisationCreditIdAndCodeDocumentAndActifTrue(id, "BULLETIN_ANNOTE")
                .isPresent();
        if ((file == null || file.isEmpty()) && !bulletinDejaDepose) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Le bulletin annoté est obligatoire au visa DGD");
        }
        if (file != null && !file.isEmpty()) {
            assertJustificatifAccepte(file);
        }

        TotauxBulletin totaux = appliquerDecisionsLignes(d, lireDecisionsLignes(decisionsJson), false);

        if (file != null && !file.isEmpty()) {
            deposerPieceDuCircuit(entity, "BULLETIN_ANNOTE", file);
        }

        appliquerTotaux(d, totaux);
        d.setStatut(StatutUtilisation.VISE);

        entity = repository.save(d);
        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(id), result);
        notifyUtilisationStatutChange(entity, StatutUtilisation.VISE, user);
        return result;
    }

    /** Totaux d'un bulletin après application des décisions par ligne. */
    private record TotauxBulletin(BigDecimal prisEnCharge, BigDecimal aPayer, BigDecimal tvaAuCI) {
    }

    private List<LiquiderUtilisationDouaneRequest.DecisionLigneRequest> lireDecisionsLignes(String decisionsJson) {
        List<LiquiderUtilisationDouaneRequest.DecisionLigneRequest> decisions;
        try {
            decisions = objectMapper.readValue(decisionsJson,
                    new TypeReference<List<LiquiderUtilisationDouaneRequest.DecisionLigneRequest>>() {});
        } catch (Exception e) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Format JSON invalide pour le champ 'decisions': " + e.getMessage());
        }
        if (decisions == null || decisions.isEmpty()) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED, "La liste des décisions par ligne est obligatoire");
        }
        return decisions;
    }

    /**
     * Affecte chaque ligne du bulletin (AU_CI ou A_PAYER), applique les valeurs corrigées et rend
     * les totaux. Partagé par le visa de la Douane, sa correction et la validation par le Trésor.
     *
     * @param retenirAffectationEnPlace sans décision explicite sur une ligne, garder l'affectation
     *                                  déjà posée (par une correction de la Douane) plutôt que la
     *                                  proposition de l'entreprise.
     */
    private TotauxBulletin appliquerDecisionsLignes(UtilisationDouaniere d,
                                                    List<LiquiderUtilisationDouaneRequest.DecisionLigneRequest> decisions,
                                                    boolean retenirAffectationEnPlace) {
        // Construire maps : décision et valeur corrigée par ligneId
        Map<Long, AffectationTaxe> decisionMap = new java.util.HashMap<>();
        Map<Long, BigDecimal> valeurMap = new java.util.HashMap<>();
        for (LiquiderUtilisationDouaneRequest.DecisionLigneRequest dec : decisions) {
            if (dec.getLigneId() == null || dec.getAffectation() == null) {
                throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED, "Chaque décision doit avoir un ligneId et une affectation");
            }
            decisionMap.put(dec.getLigneId(), dec.getAffectation());
            if (dec.getValeurTaxe() != null) {
                valeurMap.put(dec.getLigneId(), dec.getValeurTaxe());
            }
        }

        List<LigneBulletinLiquidation> lignes = ligneBulletinRepository
                .findByUtilisationDouaniere_IdOrderByTypeLigneAscIdAsc(d.getId());
        if (lignes.isEmpty()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Aucune ligne de bulletin trouvée pour cette demande");
        }

        BigDecimal totalPrisEnCharge = BigDecimal.ZERO;
        BigDecimal totalAPayer = BigDecimal.ZERO;
        BigDecimal tvaAuCI = BigDecimal.ZERO;

        for (LigneBulletinLiquidation ligne : lignes) {
            // Appliquer la valeur corrigée par le DGD si présente
            if (valeurMap.containsKey(ligne.getId())) {
                ligne.setValeurTaxe(valeurMap.get(ligne.getId()));
            }
            BigDecimal val = ligne.getValeurTaxe() != null ? ligne.getValeurTaxe() : BigDecimal.ZERO;
            AffectationTaxe aff = decisionMap.get(ligne.getId());
            if (aff == null) {
                if (val.compareTo(BigDecimal.ZERO) == 0) {
                    aff = AffectationTaxe.A_PAYER;
                } else if (retenirAffectationEnPlace && ligne.getAffectation() != null) {
                    aff = ligne.getAffectation();
                } else if (ligne.getAffectationEntreprise() != null) {
                    // Validation implicite : le DGD retient la proposition entreprise
                    aff = ligne.getAffectationEntreprise();
                } else {
                    throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                            "Décision manquante pour la ligne id=" + ligne.getId() + " (" + ligne.getCodeTaxe()
                                    + ") : aucune proposition entreprise");
                }
            }
            ligne.setAffectation(aff);
            if (aff == AffectationTaxe.AU_CI) {
                totalPrisEnCharge = totalPrisEnCharge.add(val);
                if ("TVA".equalsIgnoreCase(ligne.getCodeTaxe())) {
                    tvaAuCI = tvaAuCI.add(val);
                }
            } else {
                totalAPayer = totalAPayer.add(val);
            }
        }
        ligneBulletinRepository.saveAll(lignes);

        if (totalPrisEnCharge.compareTo(BigDecimal.ZERO) <= 0) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Le montant total pris en charge par le CI doit être > 0");
        }
        return new TotauxBulletin(totalPrisEnCharge, totalAPayer, tvaAuCI);
    }

    private static void appliquerTotaux(UtilisationDouaniere d, TotauxBulletin totaux) {
        d.setTotalPrisEnCharge(totaux.prisEnCharge());
        d.setTotalAPayer(totaux.aPayer());
        d.setMontantTVA(totaux.tvaAuCI());
        d.setMontantDroits(totaux.prisEnCharge().subtract(totaux.tvaAuCI()));
        d.setMontant(totaux.prisEnCharge());
    }

    /**
     * Dépose une pièce produite par le circuit (bulletin annoté, certificat à signer) : l'ancienne
     * version active est désactivée, pas supprimée. Le stockage précède toute mutation du dossier.
     */
    private void deposerPieceDuCircuit(UtilisationCredit entity, String codeDocument, MultipartFile file) throws IOException {
        String fileUrl = minioService.uploadFile(file);
        int version = 1;
        DocumentUtilisationCredit precedent = documentUtilisationCreditRepository
                .findByUtilisationCreditIdAndCodeDocumentAndActifTrue(entity.getId(), codeDocument)
                .orElse(null);
        if (precedent != null) {
            precedent.setActif(false);
            documentUtilisationCreditRepository.save(precedent);
            version = precedent.getVersion() != null ? precedent.getVersion() + 1 : 2;
        }
        documentUtilisationCreditRepository.save(DocumentUtilisationCredit.builder()
                .codeDocument(codeDocument)
                .nomFichier(file.getOriginalFilename() != null ? file.getOriginalFilename() : file.getName())
                .chemin(fileUrl)
                .dateUpload(Instant.now())
                .taille(file.getSize())
                .version(version)
                .actif(true)
                .utilisationCredit(entity)
                .build());
    }

    // ── Circuit « Trésor » : visas de la Douane et de la DGI (note de service du 23/12/2026) ────

    /**
     * La Douane vérifie et valide le bulletin de liquidation : le Trésor peut alors prendre le dossier
     * en charge. L'administrateur peut suppléer la Douane, avec un motif.
     *
     * <p>Statut résultant : {@link StatutUtilisation#EN_VERIFICATION}.
     */
    @Transactional
    public UtilisationCreditDto validerBulletinDgd(Long id, String motif, AuthenticatedUser user) {
        UtilisationDouaniere d = douaneDuCircuitTresor(id);
        boolean parAdmin = exigerMembreOuAdministrateur(user, Role.DGD, motif,
                "La validation du bulletin de liquidation revient à la Douane");
        if (!DelaiValidationDouane.attendLaDouane(d)) {
            throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.STATUT_INCOMPATIBLE,
                    d.getDateValidationDgd() != null
                            ? "Le bulletin est déjà validé"
                            : "Ce dossier n'attend pas la validation de la Douane. Statut actuel : " + d.getStatut());
        }
        assertRequiredDocumentsPresent(d);
        return enregistrerValidationBulletin(d, user, parAdmin, motif);
    }

    /**
     * Validation par le système, la Douane ne s'étant pas prononcée dans son délai. Les conditions sont
     * relues ici : le dossier a pu être validé, rejeté ou modifié depuis qu'il a été listé.
     *
     * @return {@code false} si le dossier n'est plus à valider
     */
    @Transactional
    public boolean validerBulletinAutomatiquement(Long id, Instant maintenant) {
        UtilisationCredit entity = repository.findById(id).orElse(null);
        if (!(entity instanceof UtilisationDouaniere d) || !delaiValidationDouane.echu(d, maintenant)) {
            return false;
        }
        enregistrerValidationBulletin(d, null, false, null);
        return true;
    }

    /** Donne 48 heures entières à la Douane sur les bulletins déposés avant que la règle existe. */
    @Transactional
    public int ouvrirDelaisManquants() {
        List<UtilisationDouaniere> sansEcheance = repository.findBulletinsSansEcheance(DelaiValidationDouane.ATTENTE_DOUANE);
        sansEcheance.forEach(delaiValidationDouane::ouvrir);
        return sansEcheance.size();
    }

    private UtilisationCreditDto enregistrerValidationBulletin(UtilisationDouaniere d, AuthenticatedUser user,
                                                               boolean parAdmin, String motif) {
        boolean automatique = user == null;
        workflow.validateTransition(d.getStatut(), StatutUtilisation.EN_VERIFICATION);
        d.setDateValidationDgd(Instant.now());
        d.setValidationDgdPar(nomComplet(user));
        d.setValidationDgdAutomatique(automatique);
        d.setStatut(StatutUtilisation.EN_VERIFICATION);
        UtilisationCredit entity = repository.save(d);

        UtilisationCreditDto result = toDto(entity);
        if (motif != null && !motif.isBlank()) {
            auditService.log(parAdmin ? AuditAction.ADMIN_CORRECTION : AuditAction.UPDATE,
                    "UtilisationCredit", String.valueOf(d.getId()), result, motif.trim());
        } else {
            auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(d.getId()),
                    Map.of("evenement", automatique
                            ? "Bulletin validé automatiquement : délai de la Douane dépassé"
                            : "Bulletin validé par la Douane",
                            "statut", StatutUtilisation.EN_VERIFICATION.name()));
        }
        workflowNotificationHelper.utilisationBulletinValide(entity, user, automatique);
        return result;
    }

    /**
     * La DGI vise la liquidation de TVA intérieure (montants, droit à déduction, factures) : visa
     * obligatoire avant la quittance et l'apurement. L'administrateur peut la suppléer, avec un motif.
     *
     * <p>Statut résultant : {@link StatutUtilisation#VISE}.
     */
    @Transactional
    public UtilisationCreditDto viserLiquidationDgi(Long id, String motif, AuthenticatedUser user) {
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND,
                        "Utilisation de crédit non trouvée: " + id));
        if (!(entity instanceof UtilisationTVAInterieure)) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Cette utilisation n'est pas de type TVA intérieure");
        }
        if (!entity.circuitTresor()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Ce dossier suit l'ancien circuit : la DGI y dépose la quittance, sans visa séparé");
        }
        boolean parAdmin = exigerMembreOuAdministrateur(user, Role.DGI, motif,
                "Le visa de la liquidation de TVA revient à la DGI");
        if (entity.getStatut() != StatutUtilisation.VALIDEE) {
            throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.STATUT_INCOMPATIBLE,
                    "La DGI vise une liquidation validée par le Trésor. Statut actuel : " + entity.getStatut());
        }
        workflow.validateTransition(entity.getStatut(), StatutUtilisation.VISE);
        entity.setDateVisaDgi(Instant.now());
        entity.setVisaDgiPar(nomComplet(user));
        entity.setStatut(StatutUtilisation.VISE);
        entity = repository.save(entity);

        UtilisationCreditDto result = toDto(entity);
        if (motif != null && !motif.isBlank()) {
            auditService.log(parAdmin ? AuditAction.ADMIN_CORRECTION : AuditAction.UPDATE,
                    "UtilisationCredit", String.valueOf(id), result, motif.trim());
        } else {
            auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(id), result);
        }
        notifyUtilisationStatutChange(entity, StatutUtilisation.VISE, user);
        return result;
    }

    /** @return {@code true} si l'administrateur agit à la place du membre (motif alors obligatoire) */
    private static boolean exigerMembreOuAdministrateur(AuthenticatedUser user, Role membre, String motif, String refus) {
        Role role = user != null ? user.getRole() : null;
        if (role == membre) {
            return false;
        }
        if (role != Role.ADMIN_SI) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, refus);
        }
        if (motif == null || motif.isBlank()) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Le motif est obligatoire quand l'administrateur agit à la place d'un membre");
        }
        return true;
    }

    private String nomComplet(AuthenticatedUser user) {
        if (user == null || user.getUserId() == null) {
            return null;
        }
        return utilisateurRepository.findById(user.getUserId())
                .map(u -> u.getNomComplet() != null && !u.getNomComplet().isBlank() ? u.getNomComplet() : u.getUsername())
                .orElse(user.getUsername());
    }

    // ── Circuit « Trésor » : instruction de la douane par la DGTCP ─────────────────────────────

    /**
     * La DGTCP demande à la Douane de corriger le bulletin (droits complémentaires, affectation d'une
     * ligne). Le dossier lui revient après correction, autant de fois que nécessaire.
     *
     * <p>Statut résultant : {@link StatutUtilisation#EN_CORRECTION_DGD}.
     */
    @Transactional
    public UtilisationCreditDto demanderCorrectionDgd(Long id, String motif, AuthenticatedUser user) {
        UtilisationDouaniere d = douaneDuCircuitTresor(id);
        if (user == null || user.getRole() != Role.DGTCP) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Seule la DGTCP sollicite une correction de la Douane");
        }
        if (motif == null || motif.isBlank()) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Le motif de la demande de correction est obligatoire");
        }
        if (d.getStatut() != StatutUtilisation.EN_VERIFICATION) {
            throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.STATUT_INCOMPATIBLE,
                    "La correction se demande pendant l'instruction par le Trésor (en vérification). "
                            + "Statut actuel : " + d.getStatut());
        }
        workflow.validateTransition(d.getStatut(), StatutUtilisation.EN_CORRECTION_DGD);
        d.setMotifCorrectionDgd(motif.trim());
        d.setDateDemandeCorrectionDgd(Instant.now());
        d.setStatut(StatutUtilisation.EN_CORRECTION_DGD);
        UtilisationCredit entity = repository.save(d);

        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(id),
                Map.of("evenement", "Correction demandée à la Douane par le Trésor", "motif", motif.trim()));
        workflowNotificationHelper.utilisationCorrectionDgd(entity, user, true, motif);
        return result;
    }

    /**
     * La Douane corrige le bulletin à la demande du Trésor et le lui renvoie : affectation des lignes,
     * valeurs corrigées, bulletin annoté obligatoire.
     *
     * <p>Statut résultant : {@link StatutUtilisation#EN_VERIFICATION}.
     */
    @Transactional(rollbackFor = Exception.class)
    public UtilisationCreditDto corrigerParDgd(Long id, String decisionsJson, MultipartFile file,
                                               AuthenticatedUser user) throws IOException {
        UtilisationDouaniere d = douaneDuCircuitTresor(id);
        if (user == null || user.getRole() != Role.DGD) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "La correction du bulletin revient à la Douane");
        }
        if (d.getStatut() != StatutUtilisation.EN_CORRECTION_DGD) {
            throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.STATUT_INCOMPATIBLE,
                    "Aucune correction n'est demandée à la Douane sur ce dossier. Statut actuel : " + d.getStatut());
        }
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Le bulletin annoté est obligatoire pour renvoyer la correction au Trésor");
        }
        assertJustificatifAccepte(file);
        workflow.validateTransition(d.getStatut(), StatutUtilisation.EN_VERIFICATION);

        TotauxBulletin totaux = appliquerDecisionsLignes(d, lireDecisionsLignes(decisionsJson), true);
        deposerPieceDuCircuit(d, "BULLETIN_ANNOTE", file);
        appliquerTotaux(d, totaux);
        d.setStatut(StatutUtilisation.EN_VERIFICATION);
        UtilisationCredit entity = repository.save(d);

        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(id), result);
        workflowNotificationHelper.utilisationCorrectionDgd(entity, user, false, null);
        return result;
    }

    /**
     * Le Trésor valide la liquidation : sans correction de la Douane, les affectations proposées par
     * l'entreprise sont retenues ; après correction, celles de la Douane.
     *
     * <p>Statut résultant : {@link StatutUtilisation#VISE}. Le chèque n'est attendu que si une part
     * reste à payer par l'entreprise ; sinon la DGTCP enregistre directement ses quittances.
     */
    @Transactional
    public UtilisationCreditDto validerLiquidationTresor(Long id, AuthenticatedUser user) {
        UtilisationDouaniere d = douaneDuCircuitTresor(id);
        if (user == null || user.getRole() != Role.DGTCP) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "La validation de la liquidation revient au Trésor");
        }
        if (DelaiValidationDouane.attendLaDouane(d)) {
            throw ApiException.conflict(ApiErrorCode.STATUT_INCOMPATIBLE, ATTENTE_VALIDATION_DOUANE);
        }
        if (d.getStatut() != StatutUtilisation.EN_VERIFICATION) {
            throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.STATUT_INCOMPATIBLE,
                    "Le dossier doit être en vérification par le Trésor. Statut actuel : " + d.getStatut());
        }
        workflow.validateTransition(d.getStatut(), StatutUtilisation.VISE);

        appliquerTotaux(d, appliquerDecisionsLignes(d, List.of(), true));
        d.setStatut(StatutUtilisation.VISE);
        UtilisationCredit entity = repository.save(d);

        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(id), result);
        notifyUtilisationStatutChange(entity, StatutUtilisation.VISE, user);
        return result;
    }

    private UtilisationDouaniere douaneDuCircuitTresor(Long id) {
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND,
                        "Utilisation de crédit non trouvée: " + id));
        if (!(entity instanceof UtilisationDouaniere d)) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Cette utilisation n'est pas de type Douane");
        }
        if (!entity.circuitTresor()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Ce dossier a été déposé avant le circuit Trésor : il suit l'ancien circuit (contrôle de la Douane)");
        }
        return d;
    }

    /**
     * Étape Entreprise : saisie du chèque certifié fourni à la douane après visa DGD.
     * Le fichier justificatif (scan du chèque) est obligatoire et enregistré dans le GED.
     * Statut résultant : {@link StatutUtilisation#CHEQUE_SAISI}.
     */
    @Transactional(rollbackFor = Exception.class)
    public UtilisationCreditDto saisirCheque(Long id, SaisirChequeRequest request, MultipartFile file, AuthenticatedUser user) throws IOException {
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisation non trouvée: " + id));
        if (!(entity instanceof UtilisationDouaniere d)) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Cette utilisation n'est pas de type Douane");
        }

        Role role = user != null ? user.getRole() : null;
        if (role != Role.ENTREPRISE && role != Role.SOUS_TRAITANT
                && role != Role.COMMISSION_RELAIS && role != Role.ADMIN_SI) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Le chèque certifié est saisi par l'entreprise titulaire, le sous-traitant demandeur "
                            + "ou la commission relais");
        }
        assertChequeSaisissable(entity);
        workflow.validateTransition(entity.getStatut(), StatutUtilisation.CHEQUE_SAISI);

        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED, "Le justificatif du chèque certifié est obligatoire");
        }
        // Le chèque couvre la part « À payer » du bulletin : un chèque inférieur passait sans
        // contrôle, et le reste dû n'était réclamé par personne (recette, R07).
        BigDecimal aPayer = d.getTotalAPayer();
        if (request.getMontantCheque() == null || request.getMontantCheque().signum() <= 0) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED, "Le montant du chèque est obligatoire");
        }
        if (aPayer != null && request.getMontantCheque().compareTo(aPayer) < 0) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Le chèque (" + request.getMontantCheque().toPlainString() + " MRU) est inférieur à la part à payer du bulletin ("
                            + aPayer.toPlainString() + " MRU).");
        }

        d.setBanqueNom(request.getBanqueNom());
        d.setNumeroCheque(request.getNumeroCheque());
        d.setMontantCheque(request.getMontantCheque());
        d.setDateCheque(request.getDateCheque() != null ? request.getDateCheque() : Instant.now());

        // Désactiver l'éventuel document précédent du même type
        documentUtilisationCreditRepository
                .findByUtilisationCreditIdAndCodeDocumentAndActifTrue(id, "CHEQUE_CERTIFIE")
                .ifPresent(prev -> {
                    prev.setActif(false);
                    documentUtilisationCreditRepository.save(prev);
                });

        // Stockage MinIO avant transition de statut (rollback si indisponible)
        String fileUrl = minioService.uploadFile(file);
        mr.gov.finances.sgci.domain.entity.DocumentUtilisationCredit doc =
                mr.gov.finances.sgci.domain.entity.DocumentUtilisationCredit.builder()
                        .codeDocument("CHEQUE_CERTIFIE")
                        .nomFichier(file.getOriginalFilename() != null ? file.getOriginalFilename() : file.getName())
                        .chemin(fileUrl)
                        .dateUpload(Instant.now())
                        .taille(file.getSize())
                        .version(1)
                        .actif(true)
                        .utilisationCredit(entity)
                        .build();
        documentUtilisationCreditRepository.save(doc);

        d.setStatut(StatutUtilisation.CHEQUE_SAISI);
        entity = repository.save(d);

        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(id), result);
        notifyUtilisationStatutChange(entity, StatutUtilisation.CHEQUE_SAISI, user);
        return result;
    }

    /**
     * Étape DGTCP : contrôle du dossier et transmission au Président.
     *
     * <p>Une fois le crédit débité — liquidation en douane, apurement en TVA intérieure — la DGTCP
     * présente le dossier au Président, qui peut encore corriger les montants
     * ({@link #modifierMontantsPresident}) avant d'émettre le certificat. Le certificat porte ainsi
     * les montants définitifs et les soldes après débit.
     *
     * <p>Statut résultant : {@link StatutUtilisation#TRANSMISE_AU_PRESIDENT}.
     */
    @Transactional
    public UtilisationCreditDto transmettreAuPresident(Long id, AuthenticatedUser user) {
        try {
            return transmettreAuPresident(id, null, user);
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
    }

    /**
     * Transmission au Président. Dans le circuit « Trésor », la DGTCP joint le certificat
     * d'utilisation qu'elle a généré — version à signer, pièce interne — et le numéro est réservé ;
     * le bulletin annoté n'est exigé que dans l'ancien circuit, où la Douane vise toujours.
     */
    @Transactional(rollbackFor = Exception.class)
    public UtilisationCreditDto transmettreAuPresident(Long id, MultipartFile certificatASigner,
                                                       AuthenticatedUser user) throws IOException {
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND,
                        "Utilisation non trouvée: " + id));
        // Idempotence : un double clic du front ne doit pas produire un 409.
        if (entity.getStatut() == StatutUtilisation.TRANSMISE_AU_PRESIDENT) {
            return toDto(entity);
        }
        // Le crédit est débité avant le certificat, pour que celui-ci porte les montants définitifs :
        // la DGTCP transmet après la liquidation (douane) ou l'apurement (TVA intérieure).
        StatutUtilisation debite = statutCreditDebite(entity);
        if (entity.getStatut() != debite || !entity.creditDebite()) {
            throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.STATUT_INCOMPATIBLE,
                    "La transmission au Président suppose le crédit débité (statut " + debite
                            + "). Statut actuel : " + entity.getStatut());
        }
        workflow.validateTransition(entity.getStatut(), StatutUtilisation.TRANSMISE_AU_PRESIDENT);
        if (user == null || user.getRole() != Role.DGTCP) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Seul DGTCP peut transmettre le dossier au Président");
        }
        if (entity.circuitTresor()) {
            if (entity.getNumeroCertificatUtilisation() == null) {
                throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.STATUT_INCOMPATIBLE,
                        "Réservez d'abord le numéro du certificat d'utilisation : il figure sur la pièce à signer");
            }
            if (certificatASigner == null || certificatASigner.isEmpty()) {
                throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                        "Le certificat d'utilisation généré par le Trésor est obligatoire à la transmission");
            }
            assertJustificatifAccepte(certificatASigner);
            deposerPieceDuCircuit(entity, "CERTIFICAT_UTILISATION_A_SIGNER", certificatASigner);
        } else if (entity instanceof UtilisationDouaniere && documentUtilisationCreditRepository
                .findByUtilisationCreditIdAndCodeDocumentAndActifTrue(id, "BULLETIN_ANNOTE").isEmpty()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Le bulletin annoté par la DGD doit être au dossier avant la transmission");
        }

        entity.setStatut(StatutUtilisation.TRANSMISE_AU_PRESIDENT);
        entity = repository.save(entity);
        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(id), result);
        notifyUtilisationStatutChange(entity, StatutUtilisation.TRANSMISE_AU_PRESIDENT, user);
        return result;
    }

    /**
     * Étape DGTCP : validation du chèque reçu et envoi au Trésor.
     * Statut résultant : {@link StatutUtilisation#ENVOYEE_AU_TRESOR}.
     */
    @Transactional
    public UtilisationCreditDto envoyerAuTresor(Long id, AuthenticatedUser user) {
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisation non trouvée: " + id));
        if (!(entity instanceof UtilisationDouaniere d)) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Cette utilisation n'est pas de type Douane");
        }

        if (entity.circuitTresor()) {
            throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.STATUT_INCOMPATIBLE,
                    "Circuit Trésor : pas d'envoi au Trésor, la DGTCP enregistre directement ses quittances");
        }
        // Le chèque saisi, le dossier part au Trésor ; le certificat viendra après la liquidation.
        // Un dossier engagé sous l'ancien ordre part, lui, de son certificat déjà émis.
        boolean ancienOrdre = entity.getStatut() == StatutUtilisation.CERTIFICAT_EMIS && !entity.creditDebite();
        if (entity.getStatut() != StatutUtilisation.CHEQUE_SAISI && !ancienOrdre) {
            throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.STATUT_INCOMPATIBLE,
                    "L'envoi au Trésor suppose le chèque certifié saisi par l'entreprise. "
                            + "Statut actuel : " + entity.getStatut());
        }
        workflow.validateTransition(entity.getStatut(), StatutUtilisation.ENVOYEE_AU_TRESOR);
        if (user == null || user.getRole() != Role.DGTCP) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Seul DGTCP peut envoyer au Trésor");
        }
        if (d.getNumeroCheque() == null || d.getNumeroCheque().isBlank()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le chèque certifié doit être saisi avant envoi au Trésor");
        }

        d.setStatut(StatutUtilisation.ENVOYEE_AU_TRESOR);
        entity = repository.save(d);
        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(id), result);
        notifyUtilisationStatutChange(entity, StatutUtilisation.ENVOYEE_AU_TRESOR, user);
        return result;
    }

    /**
     * Étape DGTCP : saisie des quittances Trésor + justificatifs (un fichier par quittance).
     * <p>
     * {@code quittancesJson} est un tableau JSON stringifié de {@link SaisirQuittancesRequest.QuittanceItem}.
     * {@code files} est une liste optionnelle de fichiers indexés sur les quittances :
     * {@code files.get(i)} correspond à {@code quittances.get(i)}.
     * Si un fichier est absent ou vide pour un index donné, la quittance est enregistrée sans justificatif.
     * </p>
     * Statut résultant : {@link StatutUtilisation#QUITTANCES_ENREGISTREES}.
     */
    @Transactional(rollbackFor = Exception.class)
    public UtilisationCreditDto saisirQuittances(Long id, String quittancesJson, List<MultipartFile> files, AuthenticatedUser user) throws IOException {
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisation non trouvée: " + id));
        if (!(entity instanceof UtilisationDouaniere d)) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Cette utilisation n'est pas de type Douane");
        }

        StatutUtilisation actuel = entity.getStatut();
        boolean etapeDuCircuitTresor = actuel == StatutUtilisation.VISE || actuel == StatutUtilisation.CHEQUE_SAISI;
        if (etapeDuCircuitTresor && !entity.circuitTresor()) {
            // Ancien circuit : les quittances suivent l'envoi au Trésor.
            throw new mr.gov.finances.sgci.workflow.WorkflowTransitionException(
                    actuel.name(), StatutUtilisation.QUITTANCES_ENREGISTREES.name(), "UtilisationCredit");
        }
        workflow.validateTransition(actuel, StatutUtilisation.QUITTANCES_ENREGISTREES);
        if (user == null || user.getRole() != Role.DGTCP) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Seul DGTCP peut saisir les quittances Trésor");
        }
        if (entity.circuitTresor() && actuel == StatutUtilisation.VISE
                && d.getTotalAPayer() != null && d.getTotalAPayer().signum() > 0) {
            throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.STATUT_INCOMPATIBLE,
                    "Une part reste à payer par l'entreprise : les quittances s'enregistrent après la saisie "
                            + "de son chèque certifié");
        }

        List<SaisirQuittancesRequest.QuittanceItem> items;
        try {
            items = objectMapper.readValue(quittancesJson,
                    new TypeReference<List<SaisirQuittancesRequest.QuittanceItem>>() {});
        } catch (Exception e) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Format JSON invalide pour le champ 'quittances': " + e.getMessage());
        }

        if (items == null || items.isEmpty()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Au moins une quittance est obligatoire");
        }

        // Supprimer les anciennes quittances et recréer
        quittanceTresorRepository.deleteByUtilisationDouaniere_Id(d.getId());

        // Et désactiver les pièces GED correspondantes. Sans cela elles restent toutes actives et
        // s'accumulent : depuis que QUITTANCE_TRESOR est paramétré, un dépôt par la route normale
        // interrogerait un code à plusieurs lignes actives et tomberait en 500.
        List<mr.gov.finances.sgci.domain.entity.DocumentUtilisationCredit> quittancesPrecedentes =
                documentUtilisationCreditRepository
                        .findByUtilisationCreditIdAndCodeDocumentAndActifTrueOrderByVersionDescIdDesc(
                                d.getId(), "QUITTANCE_TRESOR");
        if (!quittancesPrecedentes.isEmpty()) {
            quittancesPrecedentes.forEach(doc -> doc.setActif(false));
            documentUtilisationCreditRepository.saveAll(quittancesPrecedentes);
        }

        for (int i = 0; i < items.size(); i++) {
            SaisirQuittancesRequest.QuittanceItem item = items.get(i);

            // Upload du justificatif si fourni pour cet index
            String documentChemin = null;
            String documentNomFichier = null;
            MultipartFile file = (files != null && i < files.size()) ? files.get(i) : null;
            if (file != null && !file.isEmpty()) {
                documentChemin = minioService.uploadFile(file);
                documentNomFichier = file.getOriginalFilename() != null ? file.getOriginalFilename() : file.getName();

                // Enregistrer aussi dans le GED (document_utilisation_credit)
                mr.gov.finances.sgci.domain.entity.DocumentUtilisationCredit doc =
                        mr.gov.finances.sgci.domain.entity.DocumentUtilisationCredit.builder()
                                .codeDocument("QUITTANCE_TRESOR")
                                .nomFichier(documentNomFichier)
                                .chemin(documentChemin)
                                .dateUpload(Instant.now())
                                .taille(file.getSize())
                                .version(1)
                                .actif(true)
                                .utilisationCredit(entity)
                                .build();
                documentUtilisationCreditRepository.save(doc);
            }

            QuittanceTresor q = QuittanceTresor.builder()
                    .utilisationDouaniere(d)
                    .numeroQuittance(item.getNumeroQuittance())
                    .dateQuittance(item.getDateQuittance())
                    .montant(item.getMontant())
                    .referencePaiement(item.getReferencePaiement())
                    .documentChemin(documentChemin)
                    .documentNomFichier(documentNomFichier)
                    .build();
            quittanceTresorRepository.save(q);
        }

        d.setStatut(StatutUtilisation.QUITTANCES_ENREGISTREES);
        entity = repository.save(d);
        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(id), result);
        notifyUtilisationStatutChange(entity, StatutUtilisation.QUITTANCES_ENREGISTREES, user);
        return result;
    }

    /**
     * Étape DGTCP : clôture de l'utilisation, une fois le crédit débité.
     *
     * <p>Remplace l'accusé de réception de l'entreprise. L'équipe de test l'a relevé : c'est la
     * DGTCP, et non l'entreprise, qui clôture, et le manuel ne prévoit aucun accusé de réception. Ce
     * geste était de surcroît permis dès l'émission du certificat, avant la liquidation : clôturée à
     * ce stade, l'utilisation ne débitait jamais le solde du crédit.
     *
     * <p>Le crédit doit donc être débité — {@code LIQUIDEE} en douane, {@code APUREE} en TVA
     * intérieure — et le certificat émis. L'ADMIN_SI peut se substituer à la DGTCP, motif
     * obligatoire. Les clôtures automatiques, par un transfert ou par la clôture du crédit, ne passent
     * pas par ici.
     *
     * <p>Statut résultant : {@link StatutUtilisation#CLOTUREE}.
     */
    @Transactional
    public UtilisationCreditDto cloturer(Long id, String motif, AuthenticatedUser user) {
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisation non trouvée: " + id));

        Role role = user != null ? user.getRole() : null;
        if (role != Role.DGTCP && role != Role.ADMIN_SI) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "La clôture d'une utilisation revient à la DGTCP");
        }
        boolean substitution = role == Role.ADMIN_SI;
        if (substitution && (motif == null || motif.isBlank())) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Le motif est obligatoire pour une clôture par substitution administrative");
        }
        // Ordre actuel : débité puis certificat émis. Ancien ordre et reprises d'archive : débité
        // (LIQUIDEE / APUREE), le certificat étant déjà émis ou non requis.
        StatutUtilisation debite = statutCreditDebite(entity);
        boolean certificatFinal = entity.getStatut() == StatutUtilisation.CERTIFICAT_EMIS && entity.creditDebite();
        if (entity.getStatut() != debite && !certificatFinal) {
            throw ApiException.badRequest(ApiErrorCode.STATUT_INCOMPATIBLE,
                    "La clôture suppose le crédit débité et le certificat d'utilisation émis. Statut actuel : "
                            + entity.getStatut());
        }
        workflow.validateTransition(entity.getStatut(), StatutUtilisation.CLOTUREE);
        assertCertificatEmisAvantCloture(entity);

        entity.setStatut(StatutUtilisation.CLOTUREE);
        entity = repository.save(entity);
        UtilisationCreditDto result = toDto(entity);
        if (substitution) {
            Map<String, Object> trace = new HashMap<>();
            trace.put("motif", motif);
            trace.put("roleSubstitue", Role.DGTCP.name());
            trace.put("statut", StatutUtilisation.CLOTUREE.name());
            auditService.log(AuditAction.ADMIN_CORRECTION, "UtilisationCredit", String.valueOf(id), trace, motif);
        } else {
            auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(id), result);
        }
        notifyUtilisationStatutChange(entity, StatutUtilisation.CLOTUREE, user);
        return result;
    }

    /** Le statut où le crédit est débité : la liquidation en douane, l'apurement en TVA intérieure. */
    private static StatutUtilisation statutCreditDebite(UtilisationCredit u) {
        return u.getType() == TypeUtilisation.DOUANIER ? StatutUtilisation.LIQUIDEE : StatutUtilisation.APUREE;
    }

    /**
     * Étape DGTCP : exécution de la liquidation financière après le visa DGD.
     * <p>
     * <ol>
     *   <li>Débite le solde cordon de {@code totalPrisEnCharge - TVA_AU_CI}
     *       (la TVA étant traitée séparément).</li>
     *   <li>Décrémente le quota {@code tvaImportationDouane} du certificat de {@code TVA_AU_CI}.</li>
     *   <li>Alimente le stock TVA déductible de {@code TVA_AU_CI}.</li>
     * </ol>
     * Statut résultant : {@link StatutUtilisation#LIQUIDEE}.
     */
    @Transactional
    public UtilisationCreditDto liquiderDouane(Long id, AuthenticatedUser user) {
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisation de crédit non trouvée: " + id));
        if (!(entity instanceof UtilisationDouaniere d)) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Cette utilisation n'est pas de type Douane");
        }
        // Accepter QUITTANCES_ENREGISTREES (nouveau workflow) ou VISE (rétrocompatibilité)
        StatutUtilisation statut = entity.getStatut();
        if (statut != StatutUtilisation.QUITTANCES_ENREGISTREES && statut != StatutUtilisation.VISE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "La liquidation requiert le statut QUITTANCES_ENREGISTREES (ou VISE pour l'ancien workflow). Statut actuel : " + statut);
        }

        if (entity.circuitTresor() && statut != StatutUtilisation.QUITTANCES_ENREGISTREES) {
            throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.STATUT_INCOMPATIBLE,
                    "La liquidation suit l'enregistrement des quittances du Trésor. Statut actuel : " + statut);
        }
        workflow.validateTransition(entity.getStatut(), StatutUtilisation.LIQUIDEE);
        assertActorCanTransition(entity, StatutUtilisation.LIQUIDEE, user);

        // Les décisions DGD doivent avoir été enregistrées lors du visa
        if (d.getTotalPrisEnCharge() == null || d.getTotalPrisEnCharge().compareTo(BigDecimal.ZERO) <= 0) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Le visa DGD (avec les décisions AU_CI / A_PAYER) doit être enregistré avant la liquidation");
        }

        BigDecimal totalPrisEnCharge = d.getTotalPrisEnCharge();
        BigDecimal tvaAuCI = d.getMontantTVA() != null ? d.getMontantTVA() : BigDecimal.ZERO;

        // Montant imputé sur le solde cordon = partie hors TVA (la TVA est traitée via tvaImportationDouane)
        BigDecimal montantCordon = totalPrisEnCharge.subtract(tvaAuCI);

        CertificatCredit certificat = certificatRepository.findById(d.getCertificatCredit().getId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé"));

        // ── Décrémenter le quota TVA importation douane ─────────────────────
        if (tvaAuCI.compareTo(BigDecimal.ZERO) > 0) {
            if (certificat.getTvaImportationDouaneAccordee() == null && certificat.getTvaImportationDouane() != null) {
                certificat.setTvaImportationDouaneAccordee(certificat.getTvaImportationDouane());
            }
            BigDecimal quotaTVA = certificat.getTvaImportationDouane() != null ? certificat.getTvaImportationDouane() : BigDecimal.ZERO;
            if (tvaAuCI.compareTo(quotaTVA) > 0) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                        "TVA AU_CI (" + tvaAuCI + ") dépasse le quota TVA importation douane disponible (" + quotaTVA + ")");
            }
            certificat.setTvaImportationDouane(quotaTVA.subtract(tvaAuCI));
        }

        // ── Débiter le solde cordon (hors TVA) ──────────────────────────────
        BigDecimal soldeCordonAvant = certificat.getSoldeCordon() != null ? certificat.getSoldeCordon() : BigDecimal.ZERO;
        d.setSoldeCordonAvant(soldeCordonAvant);

        if (montantCordon.compareTo(BigDecimal.ZERO) > 0) {
            if (soldeCordonAvant.compareTo(montantCordon) < 0) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                        "Solde cordon insuffisant : disponible " + MontantsTexte.mru(soldeCordonAvant)
                        + ", requis " + MontantsTexte.mru(montantCordon));
            }
            certificat.setSoldeCordon(soldeCordonAvant.subtract(montantCordon));
        }
        certificatRepository.save(certificat);

        BigDecimal soldeCordonApres = certificat.getSoldeCordon() != null ? certificat.getSoldeCordon() : BigDecimal.ZERO;
        d.setSoldeCordonApres(soldeCordonApres);

        // montant = montant total pris en charge (droits + TVA) — affiché comme "Montant" sur l'utilisation
        d.setMontant(totalPrisEnCharge);
        d.setCertificatCredit(certificat);
        d.setStatut(StatutUtilisation.LIQUIDEE);
        d.setDateLiquidation(Instant.now());
        d.setEmissionCertificatRequise(Boolean.TRUE);
        // Méthode validée par la Commission : la TVA payée en douane est seulement retirée du solde
        // de TVA du cordon. Elle n'est plus mise en réserve pour être déduite d'une TVA intérieure.

        entity = repository.save(d);
        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(id), result);
        notifyUtilisationStatutChange(entity, StatutUtilisation.LIQUIDEE, user);
        return result;
    }

    /**
     * Étape Président : émission du certificat d'utilisation.
     *
     * <p>Acte réservé au Président, placé <b>avant</b> l'étape de paiement : le certificat est la
     * pièce que l'entreprise présente au Trésor (douane) ou à la DGI (TVA intérieure) pour obtenir
     * sa quittance. Le numéro ({@code CU-nnn/AAAA}) est attribué ici, et une seule fois.
     *
     * <p>Le document doit porter le numéro, donc le numéro le précède : il est réservé à part
     * ({@link #reserverNumeroCertificatUtilisation}), sans rien changer au dossier. La séquence est :
     * réservation du numéro → composition du modèle → dépôt de la pièce signée → émission. Avant le
     * 02/11/2026 l'émission attribuait le numéro elle-même, et le simple téléchargement du modèle
     * suffisait à émettre un certificat que personne n'avait signé (anomalie A34). L'émission par le
     * Président exige donc désormais la pièce signée ; elle est d'ailleurs déclenchée par son dépôt
     * ({@link #emettreApresDepotCertificatSigne}).
     *
     * <p>Statut résultant : {@link StatutUtilisation#CERTIFICAT_EMIS}, d'où le dossier repart vers
     * {@code ENVOYEE_AU_TRESOR} en douane ou {@code QUITTANCE_DGI_ENREGISTREE} en TVA intérieure.
     */
    @Transactional
    public UtilisationCreditDto emettreCertificatUtilisation(Long id, AuthenticatedUser user) {
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND,
                        "Utilisation de crédit non trouvée: " + id));
        if (entity.getStatut() != StatutUtilisation.CERTIFICAT_EMIS) {
            String code = codeBlocageEmissionCertificat(entity, user, Role.PRESIDENT);
            if (code != null) {
                throw exceptionBlocageEmissionCertificat(code, entity, user, Role.PRESIDENT);
            }
        }
        if (entity.getStatut() != StatutUtilisation.CERTIFICAT_EMIS && !certificatSigneDepose(id)) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT,
                    "Le certificat d'utilisation n'est émis qu'au dépôt du document signé : "
                            + "téléversez d'abord le certificat signé, ou utilisez la signature automatique");
        }
        return appliquerEmissionCertificat(entity, user, Role.PRESIDENT);
    }

    /**
     * Réserve le numéro du certificat d'utilisation pour composer le modèle à signer, sans changer le
     * statut du dossier. Idempotent : un second appel rend le même numéro.
     *
     * <p>Mêmes portes que l'émission (rôle Président, dossier au statut préalable) : un numéro ne se
     * consomme pas pour un dossier qui ne pourrait pas être émis.
     */
    @Transactional
    public UtilisationCreditDto reserverNumeroCertificatUtilisation(Long id, AuthenticatedUser user) {
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND,
                        "Utilisation de crédit non trouvée: " + id));
        if (entity.getNumeroCertificatUtilisation() != null
                || entity.getStatut() == StatutUtilisation.CERTIFICAT_EMIS) {
            return toDto(entity);
        }
        if (entity.circuitTresor() && user != null && user.getRole() == Role.DGTCP) {
            // Circuit « Trésor » : la DGTCP génère le certificat, qui porte le numéro, avant de le
            // transmettre au Président. Le crédit doit être débité, comme pour la transmission.
            StatutUtilisation debite = statutCreditDebite(entity);
            if (entity.getStatut() != debite || !entity.creditDebite()) {
                throw new ApiException(HttpStatus.CONFLICT.value(), ApiErrorCode.STATUT_INCOMPATIBLE,
                        "Le numéro se réserve une fois le crédit débité (statut " + debite
                                + "). Statut actuel : " + entity.getStatut());
            }
        } else {
            String code = codeBlocageEmissionCertificat(entity, user, Role.PRESIDENT);
            if (code != null) {
                throw exceptionBlocageEmissionCertificat(code, entity, user, Role.PRESIDENT);
            }
        }
        entity.setNumeroCertificatUtilisation(referenceSequenceGenerator
                .nextSansMois(ReferenceSequenceGenerator.PREFIX_CERTIFICAT_UTILISATION));
        entity.setDateCertificatUtilisation(Instant.now());
        entity = repository.save(entity);
        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(entity.getId()), result);
        return result;
    }

    /**
     * Émission déclenchée par le dépôt du certificat signé par le Président. Ne lève rien : la pièce
     * est déjà enregistrée, et un dossier qui ne peut pas encore être émis (statut, rôle) garde
     * simplement son document jusqu'à l'émission.
     */
    @Transactional
    public void emettreApresDepotCertificatSigne(Long id, AuthenticatedUser user) {
        UtilisationCredit entity = repository.findById(id).orElse(null);
        if (entity == null || entity.getStatut() == StatutUtilisation.CERTIFICAT_EMIS
                || codeBlocageEmissionCertificat(entity, user, Role.PRESIDENT) != null) {
            return;
        }
        appliquerEmissionCertificat(entity, user, Role.PRESIDENT);
    }

    private boolean certificatSigneDepose(Long utilisationId) {
        return documentService.findActiveDocumentTypes(utilisationId)
                .contains(TypeDocument.CERTIFICAT_UTILISATION.name());
    }

    /**
     * Substitution administrative de l'émission : l'ADMIN_SI agit à la place du Président.
     *
     * <p>Même pattern que {@code adminVisaPourRole} / {@code adminValiderPourPresident} — motif
     * obligatoire et trace {@link AuditAction#ADMIN_CORRECTION} — à une différence près : la pièce
     * signée ne peut pas être exigée au moment de l'émission, puisqu'elle doit porter le numéro que
     * l'émission attribue. Elle est donc acceptée ici de façon optionnelle, et déposée juste après
     * la numérotation. Le fichier passe par cette route parce que l'ADMIN_SI ne détient pas
     * {@code utilisation.*.document.upload} et ne peut donc pas utiliser {@code POST /{id}/documents}.
     */
    @Transactional(rollbackFor = Exception.class)
    public UtilisationCreditDto adminEmettreCertificatUtilisation(Long id, String motif,
                                                                  MultipartFile file,
                                                                  AuthenticatedUser user) throws IOException {
        if (user == null || user.getRole() != Role.ADMIN_SI) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Seul l'administrateur SI peut émettre le certificat à la place du Président");
        }
        if (motif == null || motif.isBlank()) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Le motif est obligatoire pour une émission par substitution administrative");
        }
        UtilisationCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND,
                        "Utilisation de crédit non trouvée: " + id));

        UtilisationCreditDto result = appliquerEmissionCertificat(entity, user, Role.ADMIN_SI);

        // Le numéro existe désormais : la pièce signée peut être déposée dans la même requête.
        if (file != null && !file.isEmpty()) {
            documentService.adminReplace(id, TypeDocument.CERTIFICAT_UTILISATION.name(), motif, file, user);
        }

        Map<String, Object> trace = new HashMap<>();
        trace.put("motif", motif);
        trace.put("roleSubstitue", Role.PRESIDENT.name());
        trace.put("numeroCertificatUtilisation", result.getNumeroCertificatUtilisation());
        trace.put("documentDepose", file != null && !file.isEmpty());
        auditService.log(AuditAction.ADMIN_CORRECTION, "UtilisationCredit", String.valueOf(id), trace, motif);
        return result;
    }

    /** Corps commun aux deux routes d'émission ; {@code roleAttendu} n'en change que la porte. */
    private UtilisationCreditDto appliquerEmissionCertificat(UtilisationCredit entity,
                                                             AuthenticatedUser user,
                                                             Role roleAttendu) {
        // Idempotence : un double clic du front ne doit pas produire un 409.
        if (entity.getStatut() == StatutUtilisation.CERTIFICAT_EMIS) {
            return toDto(entity);
        }

        String code = codeBlocageEmissionCertificat(entity, user, roleAttendu);
        if (code != null) {
            throw exceptionBlocageEmissionCertificat(code, entity, user, roleAttendu);
        }

        workflow.validateTransition(entity.getStatut(), StatutUtilisation.CERTIFICAT_EMIS);
        assertActorCanTransition(entity, StatutUtilisation.CERTIFICAT_EMIS, user);

        // nextSansMois est en REQUIRES_NEW : la séquence est consommée même si cette transaction
        // échoue ensuite. Toutes les validations doivent donc précéder cette affectation.
        // Et jamais de renumérotation : un dossier TVA apuré sous l'ancienne règle garde son numéro.
        if (entity.getNumeroCertificatUtilisation() == null) {
            entity.setNumeroCertificatUtilisation(referenceSequenceGenerator
                    .nextSansMois(ReferenceSequenceGenerator.PREFIX_CERTIFICAT_UTILISATION));
            entity.setDateCertificatUtilisation(Instant.now());
        }
        entity.setStatut(StatutUtilisation.CERTIFICAT_EMIS);

        entity = repository.save(entity);
        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(entity.getId()), result);
        notifyUtilisationStatutChange(entity, StatutUtilisation.CERTIFICAT_EMIS, user);
        return result;
    }

    /**
     * Cause du blocage de l'émission, {@code null} si rien ne s'y oppose.
     *
     * <p>Source de vérité unique : {@link #exceptionBlocageEmissionCertificat} lève l'exception
     * correspondante et {@link #etatEmissionCertificat} expose le même code. Aucun client n'a donc
     * à réécrire la règle.
     */
    private String codeBlocageEmissionCertificat(UtilisationCredit u, AuthenticatedUser user, Role roleAttendu) {
        Role role = user != null ? user.getRole() : null;
        if (role != roleAttendu) {
            return "ROLE_NON_HABILITE";
        }
        if (u.getStatut() != statutPrealableEmission(u)) {
            return "STATUT_INCOMPATIBLE";
        }
        return null;
    }

    /**
      * L'étape dont l'émission dépend : la transmission par la DGTCP en douane, la validation en
      * TVA intérieure.
      *
      * <p>Le certificat d'utilisation est la pièce que l'entreprise présente au Trésor ou à la DGI
      * pour obtenir sa quittance : il doit donc exister <b>avant</b> cette présentation, et non
      * après le calcul financier qui la suit.
      */
    private static StatutUtilisation statutPrealableEmission(UtilisationCredit u) {
        // Les deux branches : le dossier débité, transmis par la DGTCP. Un dossier douane transmis
        // sous l'ancien ordre (sans débit) est aussi à ce statut et s'émet de même ; un dossier TVA
        // validé sous l'ancien ordre suit désormais la quittance DGI puis l'apurement.
        return StatutUtilisation.TRANSMISE_AU_PRESIDENT;
    }

    /** Exception correspondant à un code de blocage : message et code restent solidaires. */
    private ApiException exceptionBlocageEmissionCertificat(String code, UtilisationCredit u,
                                                            AuthenticatedUser user, Role roleAttendu) {
        switch (code) {
            case "ROLE_NON_HABILITE":
                return ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                        "Émission du certificat d'utilisation réservée au rôle " + roleAttendu
                                + ". Rôle courant : " + (user != null ? user.getRole() : null));
            case "STATUT_INCOMPATIBLE":
                return ApiException.badRequest(ApiErrorCode.STATUT_INCOMPATIBLE,
                        "L'émission suppose le dossier instruit et transmis (statut "
                                + statutPrealableEmission(u) + "). Statut actuel : " + u.getStatut());
            default:
                return ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                        "Émission du certificat impossible");
        }
    }

    /** État d'émission, pour piloter le bouton et son message côté front. */
    @Transactional(readOnly = true)
    public CertificatUtilisationEmissionDto etatEmissionCertificat(Long id, AuthenticatedUser user) {
        UtilisationCredit u = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND,
                        "Utilisation de crédit non trouvée: " + id));
        // La route est ouverte aux permissions de consultation du solde, que détient l'entreprise :
        // sans ce contrôle, elle lisait l'état — et le numéro — de n'importe quelle utilisation.
        if (user != null) {
            assertCanViewUtilisation(user, u);
        }
        boolean communicable = certificatUtilisationCommunicable(u, user != null ? user.getRole() : null);
        boolean dejaEmis = u.getStatut() == StatutUtilisation.CERTIFICAT_EMIS;
        String code = dejaEmis ? null : codeBlocageEmissionCertificat(u, user, Role.PRESIDENT);
        return CertificatUtilisationEmissionDto.builder()
                .emissible(code == null && !dejaEmis)
                .codeBlocage(code)
                .motifBlocage(code == null ? null
                        : exceptionBlocageEmissionCertificat(code, u, user, Role.PRESIDENT).getMessage())
                .statut(u.getStatut())
                .statutPrealableAttendu(statutPrealableEmission(u))
                .numeroCertificatUtilisation(communicable ? u.getNumeroCertificatUtilisation() : null)
                .dateCertificatUtilisation(communicable ? u.getDateCertificatUtilisation() : null)
                .certificatSigneDepose(documentService.findActiveDocumentTypes(id)
                        .contains(TypeDocument.CERTIFICAT_UTILISATION.name()))
                .build();
    }

    /**
     * Le certificat d'utilisation doit avoir été émis par le Président avant la clôture.
     *
     * <p>Trois exemptions, dans cet ordre. {@code emissionCertificatRequise = FALSE} marque les
     * dossiers arrivés à leur statut final avant l'introduction de l'étape — le contrôle de la base
     * de production en a dénombré 107, liquidés ou apurés entre 2023 et 2025 : les bloquer serait une
     * régression pure. {@code origineArchiveLibelle} couvre les reprises d'archive, et la présence
     * d'un numéro les dossiers TVA numérotés sous l'ancienne règle, quand l'apurement numérotait
     * lui-même.
     *
     * <p>Aucune de ces exemptions n'est une date de bascule codée en dur : le marqueur est posé par
     * le calcul de la DGTCP lui-même, de sorte que le rattrapage au démarrage ne peut pas déborder
     * sur les dossiers instruits ensuite.
     */
    private void assertCertificatEmisAvantCloture(UtilisationCredit u) {
        if (u.getNumeroCertificatUtilisation() != null) {
            return;                       // certificat émis : c'est le discriminant principal
        }
        if (Boolean.FALSE.equals(u.getEmissionCertificatRequise())) {
            return;                       // dossier historique, antérieur à l'étape d'émission
        }
        if (u.getOrigineArchiveLibelle() != null) {
            return;                       // reprise d'archive : jamais passée par le circuit
        }
        throw ApiException.conflict(ApiErrorCode.CERTIFICAT_UTILISATION_NON_EMIS,
                "Le certificat d'utilisation doit être émis par le Président avant la clôture");
    }

    @Transactional
    public UtilisationCreditDto updateStatut(Long id, StatutUtilisation statut, AuthenticatedUser user) {
        return updateStatut(id, statut, null, user);
    }

    /**
     * @param motif obligatoire pour un rejet définitif ({@code REJETEE}) : conservé sur le dossier
     *              et repris dans la notification ; ignoré pour les autres statuts
     */
    @Transactional
    public UtilisationCreditDto updateStatut(Long id, StatutUtilisation statut, String motif, AuthenticatedUser user) {
        UtilisationCredit entity = repository.findById(id).orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisation de crédit non trouvée: " + id));
        if (entity.getStatut() == StatutUtilisation.BROUILLON && statut == StatutUtilisation.DEMANDEE) {
            return soumettreBrouillon(id, user);
        }
        // Une seule porte vers la clôture : sans ce renvoi, PATCH /statut offrait une seconde
        // clôture, permise à l'entreprise et avant le débit du crédit.
        if (statut == StatutUtilisation.CLOTUREE) {
            return cloturer(id, null, user);
        }
        workflow.validateTransition(entity.getStatut(), statut);

        assertActorCanTransition(entity, statut, user);

        if (entity.getType() == TypeUtilisation.DOUANIER && statut == StatutUtilisation.LIQUIDEE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Liquidation Douane: veuillez utiliser POST /{id}/liquidation-douane avec les montants d'imputation");
        }
        if (entity.getType() == TypeUtilisation.TVA_INTERIEURE && statut == StatutUtilisation.APUREE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Apurement TVA: veuillez utiliser POST /{id}/apurement-tva (calcul FIFO automatique)");
        }
        // Le Président détient toutes les permissions énumérées par PATCH /{id}/statut : il
        // franchit l'annotation. Seul ce garde-fou applicatif force le passage par la route dédiée.
        if (statut == StatutUtilisation.CERTIFICAT_EMIS) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Émission du certificat d'utilisation : veuillez utiliser POST /{id}/certificat-utilisation");
        }
        // La DGTCP détient les permissions listées par PATCH /{id}/statut : sans ce garde-fou elle
        // atteindrait le statut en contournant les contrôles de transmettreAuPresident.
        if (statut == StatutUtilisation.TRANSMISE_AU_PRESIDENT) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Transmission au Président : veuillez utiliser POST /{id}/transmission-president");
        }
        if (statut == StatutUtilisation.ENVOYEE_AU_TRESOR || statut == StatutUtilisation.QUITTANCE_DGI_ENREGISTREE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Étape de paiement : veuillez utiliser la route dédiée (envoi au Trésor, quittance DGI)");
        }
        // Circuit « Trésor », douane : ces deux étapes portent un visa et des totaux que seules leurs
        // routes enregistrent ; par ici, le Trésor se passerait de la validation de la Douane.
        if (entity.circuitTresor() && entity.getType() == TypeUtilisation.DOUANIER
                && (statut == StatutUtilisation.EN_VERIFICATION || statut == StatutUtilisation.VISE)) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Étape du bulletin : veuillez utiliser la route dédiée (validation de la Douane, validation du Trésor)");
        }
        if ((statut == StatutUtilisation.REJETEE || statut == StatutUtilisation.INCOMPLETE) && entity.creditDebite()) {
            throw ApiException.conflict(ApiErrorCode.STATUT_INCOMPATIBLE,
                    "Le crédit est déjà débité : le Président corrige les montants au lieu de rejeter");
        }
        if (statut == StatutUtilisation.EN_VERIFICATION) {
            assertRequiredDocumentsPresent(entity);
        }
        // Un rejet définitif clôt le dossier sans retour : il se motive, comme celui d'une demande
        // de correction. Sans motif, l'entreprise ne savait pas pourquoi (recette, R23).
        if (statut == StatutUtilisation.REJETEE) {
            if (motif == null || motif.isBlank()) {
                throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                        "Le motif du rejet définitif est obligatoire.");
            }
            entity.setMotifRejet(motif.trim());
            entity.setDateRejet(Instant.now());
        }

        entity.setStatut(statut);
        if (statut == StatutUtilisation.VALIDEE) {
            // Nouvelle validation du Trésor : un visa antérieur de la DGI portait sur une autre version.
            entity.setDateVisaDgi(null);
            entity.setVisaDgiPar(null);
        }
        entity = repository.save(entity);
        UtilisationCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "UtilisationCredit", String.valueOf(id), result);
        notifyUtilisationStatutChange(entity, statut, user);
        return result;
    }

    @Transactional(readOnly = true)
    public List<QuittanceTresorDto> getQuittances(Long utilisationId, AuthenticatedUser user) {
        UtilisationCreditDto dossier = findById(utilisationId, user);
        // Les montants et références restent lisibles : c'est le justificatif scanné qui est
        // réservé, pas le fait qu'une quittance existe.
        boolean justificatifsVisibles = dossier != null && visibiliteDocumentService.visiblePour(
                ProcessusDocument.UTILISATION_CI_DOUANE, "QUITTANCE_TRESOR",
                OuvertureDocumentsPolicy.etat(dossier.getStatut(), dossier.isCircuitTresor()),
                user != null ? user.getRole() : null);
        return quittanceTresorRepository.findByUtilisationDouaniere_IdOrderByDateQuittanceAscIdAsc(utilisationId)
                .stream()
                .map(q -> QuittanceTresorDto.builder()
                        .id(q.getId())
                        .numeroQuittance(q.getNumeroQuittance())
                        .dateQuittance(q.getDateQuittance())
                        .montant(q.getMontant())
                        .referencePaiement(q.getReferencePaiement())
                        .utilisationDouaniereId(utilisationId)
                        .documentChemin(justificatifsVisibles ? q.getDocumentChemin() : null)
                        .documentNomFichier(justificatifsVisibles ? q.getDocumentNomFichier() : null)
                        .build())
                .collect(Collectors.toList());
    }

    /**
     * Retire du DTO les justificatifs que l'appelant n'a pas à voir.
     *
     * <p>Post-traitement, et non seconde branche de construction : {@code toDto} sert aussi à
     * alimenter le journal d'audit, qui doit conserver la forme complète. On construit donc une fois,
     * on journalise, puis on masque pour la réponse.
     */
    private UtilisationCreditDto appliquerVisibiliteDocuments(UtilisationCreditDto dto,
                                                              UtilisationCredit utilisation,
                                                              AuthenticatedUser user) {
        if (dto == null) {
            return null;
        }
        Role role = user != null ? user.getRole() : null;
        if (VisibiliteDocumentService.acteurVoitTout(role)) {
            dto.setCertificatUtilisationCommunicable(true);
            return dto;
        }
        Object statut = OuvertureDocumentsPolicy.etat(utilisation);
        // Le numéro suit la pièce : le montrer avant elle, c'était annoncer un certificat que
        // l'entreprise ne peut pas encore ouvrir.
        boolean certificatCommunicable = certificatUtilisationCommunicable(utilisation, role);
        dto.setCertificatUtilisationCommunicable(certificatCommunicable);
        if (!certificatCommunicable) {
            dto.setNumeroCertificatUtilisation(null);
            dto.setDateCertificatUtilisation(null);
        }
        if (!visibiliteDocumentService.visiblePour(
                ProcessusDocument.UTILISATION_CI_DOUANE, "QUITTANCE_TRESOR", statut, role)
                && dto.getQuittances() != null) {
            dto.getQuittances().forEach(q -> {
                q.setDocumentChemin(null);
                q.setDocumentNomFichier(null);
            });
        }
        if (!visibiliteDocumentService.visiblePour(
                ProcessusDocument.UTILISATION_CI_TVA_INTERIEURE, "QUITTANCE_DGI", statut, role)
                && dto.getQuittanceDgi() != null) {
            dto.getQuittanceDgi().setDocumentChemin(null);
            dto.getQuittanceDgi().setDocumentNomFichier(null);
            dto.getQuittanceDgi().setDocumentId(null);
        }
        return dto;
    }

    /**
     * Le certificat d'utilisation est-il communicable à ce rôle ?
     *
     * <p>Toujours aux directions. Au déposant, selon la règle d'ouverture du circuit : à partir de
     * l'envoi au Trésor en douane, de l'enregistrement de la quittance DGI en TVA intérieure. Même
     * décision que pour la pièce elle-même, de sorte que la carte du certificat, son numéro et son
     * téléchargement apparaissent ensemble.
     */
    private boolean certificatUtilisationCommunicable(UtilisationCredit utilisation, Role role) {
        return visibiliteDocumentService.visiblePour(resolveProcessus(utilisation),
                TypeDocument.CERTIFICAT_UTILISATION.name(), OuvertureDocumentsPolicy.etat(utilisation), role);
    }

    /** Délègue à la résolution partagée : trois copies de cette règle finiraient par diverger. */
    private ProcessusDocument resolveProcessus(UtilisationCredit utilisation) {
        return VisibiliteDocumentService.processusDe(utilisation);
    }

    private void assertActorCanTransition(UtilisationCredit utilisation, StatutUtilisation to, AuthenticatedUser user) {
        if (user == null || user.getRole() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        if (utilisation == null || utilisation.getType() == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Type d'utilisation manquant");
        }
        Role role = user.getRole();

        // Verrouillage métier par type (TDR)
        if (utilisation.getType() == TypeUtilisation.DOUANIER) {
            Set<StatutUtilisation> douaneAllowed = EnumSet.of(
                    StatutUtilisation.INCOMPLETE, StatutUtilisation.A_RECONTROLER,
                    StatutUtilisation.EN_VERIFICATION,
                    StatutUtilisation.VISE, StatutUtilisation.EN_CONTROLE_DGD,
                    StatutUtilisation.CHEQUE_SAISI, StatutUtilisation.TRANSMISE_AU_PRESIDENT,
                    StatutUtilisation.ENVOYEE_AU_TRESOR,
                    StatutUtilisation.QUITTANCES_ENREGISTREES,
                    StatutUtilisation.LIQUIDEE, StatutUtilisation.CERTIFICAT_EMIS,
                    StatutUtilisation.CLOTUREE,
                    StatutUtilisation.REJETEE);
            if (!douaneAllowed.contains(to)) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                        "Transition non autorisée (Douane): vers " + to);
            }
        }
        if (utilisation.getType() == TypeUtilisation.TVA_INTERIEURE) {
            if (to != StatutUtilisation.INCOMPLETE
                    && to != StatutUtilisation.A_RECONTROLER
                    && to != StatutUtilisation.EN_VERIFICATION
                    && to != StatutUtilisation.VALIDEE
                    && to != StatutUtilisation.APUREE
                    && to != StatutUtilisation.CERTIFICAT_EMIS
                    && to != StatutUtilisation.REJETEE) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                        "Transition non autorisée (TVA intérieure): vers " + to);
            }
        }

        if (to == StatutUtilisation.INCOMPLETE || to == StatutUtilisation.A_RECONTROLER) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Transition " + to + " est gérée automatiquement par le système (rejet temporaire / résolution)");
        }

        if (utilisation.getType() == TypeUtilisation.DOUANIER && utilisation.circuitTresor()) {
            assertActeurCircuitTresorDouane(utilisation, to, role);
            return;
        }

        if (utilisation.getType() == TypeUtilisation.DOUANIER) {
            // Étapes DGD
            if (to == StatutUtilisation.EN_VERIFICATION || to == StatutUtilisation.VISE
                    || to == StatutUtilisation.EN_CONTROLE_DGD) {
                if (role != Role.DGD) {
                    throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Seul DGD peut traiter cette étape Douane");
                }
                return;
            }
            // Étapes DGTCP
            if (to == StatutUtilisation.TRANSMISE_AU_PRESIDENT
                    || to == StatutUtilisation.ENVOYEE_AU_TRESOR
                    || to == StatutUtilisation.QUITTANCES_ENREGISTREES
                    || to == StatutUtilisation.LIQUIDEE) {
                if (role != Role.DGTCP) {
                    throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Seul DGTCP peut traiter cette étape Douane");
                }
                return;
            }
            // Étape Président : l'émission du certificat, postérieure au calcul DGTCP.
            if (to == StatutUtilisation.CERTIFICAT_EMIS) {
                assertPeutEmettreCertificat(role);
                return;
            }
            // Étape Entreprise / Commission Relais : le chèque
            if (to == StatutUtilisation.CHEQUE_SAISI) {
                if (role != Role.ENTREPRISE && role != Role.COMMISSION_RELAIS) {
                    throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Seule l'entreprise peut effectuer cette action");
                }
                return;
            }
            // La clôture passe par cloturer(), qui porte ses propres contrôles ; ce rappel ne sert
            // qu'à ce qu'aucun autre chemin ne la rouvre à l'entreprise.
            if (to == StatutUtilisation.CLOTUREE) {
                if (role != Role.DGTCP && role != Role.ADMIN_SI) {
                    throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "La clôture d'une utilisation revient à la DGTCP");
                }
                return;
            }
            if (to == StatutUtilisation.REJETEE) {
                if (role != Role.DGD && role != Role.DGTCP) {
                    throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Seul DGD ou DGTCP peut rejeter l'utilisation Douane");
                }
                return;
            }
            return;
        }

        if (utilisation.getType() == TypeUtilisation.TVA_INTERIEURE) {
            // L'émission du certificat se teste AVANT la porte DGTCP : ce bloc n'a pas de
            // return par cible, donc inverser l'ordre rendrait la porte présidentielle
            // inatteignable et reproduirait le 403 que cette étape corrige.
            if (to == StatutUtilisation.CERTIFICAT_EMIS) {
                assertPeutEmettreCertificat(role);
                return;
            }
            if (role != Role.DGTCP) {
                throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Seul DGTCP peut traiter les utilisations TVA intérieure");
            }
        }
    }

    /**
     * Circuit « Trésor », douane : la Douane valide le bulletin ({@link #validerBulletinDgd}), puis la
     * DGTCP instruit. La Douane corrige ensuite sur demande, par {@link #corrigerParDgd}.
     */
    private void assertActeurCircuitTresorDouane(UtilisationCredit utilisation, StatutUtilisation to, Role role) {
        if (to == StatutUtilisation.EN_VERIFICATION && role != Role.DGD) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "La Douane valide d'abord le bulletin de liquidation ; le Trésor prend ensuite le dossier en charge");
        }
        if (to == StatutUtilisation.REJETEE && role == Role.DGTCP && DelaiValidationDouane.attendLaDouane(utilisation)) {
            throw ApiException.conflict(ApiErrorCode.STATUT_INCOMPATIBLE, ATTENTE_VALIDATION_DOUANE);
        }
        switch (to) {
            case EN_VERIFICATION -> { }
            case VISE, QUITTANCES_ENREGISTREES, LIQUIDEE, TRANSMISE_AU_PRESIDENT, REJETEE -> {
                if (role != Role.DGTCP) {
                    throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                            "Cette étape revient à la DGTCP");
                }
            }
            case CERTIFICAT_EMIS -> assertPeutEmettreCertificat(role);
            case CHEQUE_SAISI -> {
                if (role != Role.ENTREPRISE && role != Role.COMMISSION_RELAIS) {
                    throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Seule l'entreprise peut effectuer cette action");
                }
            }
            case CLOTUREE -> {
                if (role != Role.DGTCP && role != Role.ADMIN_SI) {
                    throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "La clôture d'une utilisation revient à la DGTCP");
                }
            }
            default -> throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Étape absente du circuit Trésor : " + to);
        }
    }

    /**
     * Porte de rôle de l'émission du certificat d'utilisation, commune aux deux branches.
     *
     * <p>{@code ADMIN_SI} est admis ici pour la seule route de substitution
     * ({@code POST /{id}/certificat-utilisation/admin}) : la route ordinaire exige la permission
     * {@code utilisation.president.certificat.emettre}, qu'il ne détient pas, et
     * {@link #codeBlocageEmissionCertificat} y réclame explicitement le rôle PRESIDENT.
     */
    private void assertPeutEmettreCertificat(Role role) {
        if (role != Role.PRESIDENT && role != Role.ADMIN_SI) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Seul le Président peut émettre le certificat d'utilisation");
        }
    }

    private UtilisationCreditDto toDto(UtilisationCredit u) {
        CertificatCredit cert = u.getCertificatCredit();
        Long titId = cert != null && cert.getEntreprise() != null ? cert.getEntreprise().getId() : null;
        String titRs = cert != null && cert.getEntreprise() != null ? cert.getEntreprise().getRaisonSociale() : null;
        Long demandeurId = u.getEntreprise() != null ? u.getEntreprise().getId() : null;
        boolean demandeurSt = titId != null && demandeurId != null && !titId.equals(demandeurId);

        UtilisationCreditDto.UtilisationCreditDtoBuilder b = UtilisationCreditDto.builder()
                .origineArchiveLibelle(u.getOrigineArchiveLibelle())
                .montantImputeAvantModification(u.getMontantImputeAvantModification())
                .motifModificationPresident(u.getMotifModificationPresident())
                .dateModificationPresident(u.getDateModificationPresident())
                .creditDebite(u.creditDebite())
                .circuitTresor(u.circuitTresor())
                .motifCorrectionDgd(u.getMotifCorrectionDgd())
                .dateDemandeCorrectionDgd(u.getDateDemandeCorrectionDgd())
                .dateLimiteValidationDgd(DelaiValidationDouane.attendLaDouane(u) ? delaiValidationDouane.echeance(u) : null)
                .dateValidationDgd(u.getDateValidationDgd())
                .validationDgdPar(u.getValidationDgdPar())
                .validationDgdAutomatique(u.getValidationDgdAutomatique())
                .dateVisaDgi(u.getDateVisaDgi())
                .visaDgiPar(u.getVisaDgiPar())
                .motifRejet(u.getMotifRejet())
                .dateRejet(u.getDateRejet())
                // Portes par la classe mere : les deux branches ont un certificat d'utilisation.
                .numeroCertificatUtilisation(u.getNumeroCertificatUtilisation())
                .dateCertificatUtilisation(u.getDateCertificatUtilisation())
                .repriseArchive(u.getOrigineArchiveLibelle() != null)
                .id(u.getId())
                .reference(u.getReference())
                .referenceDepot(u.getReferenceDepot())
                .rangCredit(u.getRangCredit())
                .type(u.getType())
                .dateDemande(u.getDateDemande())
                .montant(u.getMontant())
                .statut(u.getStatut())
                .dateLiquidation(u.getDateLiquidation())
                .certificatCreditId(cert != null ? cert.getId() : null)
                .certificatNumero(cert != null ? cert.getNumero() : null)
                .certificatReference(cert != null ? cert.getReference() : null)
                .entrepriseId(demandeurId)
                .entrepriseNom(u.getEntreprise() != null ? u.getEntreprise().getRaisonSociale() : null)
                .certificatTitulaireEntrepriseId(titId)
                .certificatTitulaireRaisonSociale(titRs)
                .demandeurEstSousTraitant(demandeurSt);

        if (u instanceof UtilisationDouaniere d) {
            List<LigneBulletinDto> lignesDto = d.getLignes() == null ? List.of() :
                    d.getLignes().stream()
                            .map(l -> {
                                Boolean modifieeParDgd = null;
                                if (l.getAffectation() != null && l.getAffectationEntreprise() != null) {
                                    modifieeParDgd = l.getAffectation() != l.getAffectationEntreprise();
                                }
                                return LigneBulletinDto.builder()
                                        .id(l.getId())
                                        .codeTaxe(l.getCodeTaxe())
                                        .denominationTaxe(l.getDenominationTaxe())
                                        .typeLigne(l.getTypeLigne())
                                        .valeurTaxe(l.getValeurTaxe())
                                        .affectationEntreprise(l.getAffectationEntreprise())
                                        .affectation(l.getAffectation())
                                        .affectationModifieeParDgd(modifieeParDgd)
                                        .build();
                            })
                            .collect(Collectors.toList());
            List<QuittanceTresorDto> quittancesDto = d.getQuittances() == null ? List.of() :
                    d.getQuittances().stream()
                            .map(q -> QuittanceTresorDto.builder()
                                    .id(q.getId())
                                    .numeroQuittance(q.getNumeroQuittance())
                                    .dateQuittance(q.getDateQuittance())
                                    .montant(q.getMontant())
                                    .referencePaiement(q.getReferencePaiement())
                                    .utilisationDouaniereId(d.getId())
                                    .documentChemin(q.getDocumentChemin())
                                    .documentNomFichier(q.getDocumentNomFichier())
                                    .build())
                            .collect(Collectors.toList());
            b.numeroDeclaration(d.getNumeroDeclaration())
                    .numerosDeclaration(d.numerosDeclarationEffectifs())
                    .numeroBulletin(d.getNumeroBulletin())
                    .dateDeclaration(d.getDateDeclaration())
                    .enregistreeSYDONIA(d.getEnregistreeSYDONIA())
                    .soldeCordonAvant(d.getSoldeCordonAvant())
                    .soldeCordonApres(d.getSoldeCordonApres())
                    .lignes(lignesDto)
                    .totalPrisEnCharge(d.getTotalPrisEnCharge())
                    .totalAPayer(d.getTotalAPayer())
                    .montantTVADouane(d.getMontantTVA())
                    .montantDroits(d.getMontantDroits())
                    .banqueNom(d.getBanqueNom())
                    .numeroCheque(d.getNumeroCheque())
                    .montantCheque(d.getMontantCheque())
                    .dateCheque(d.getDateCheque())
                    .quittances(quittancesDto);
        } else if (u instanceof UtilisationTVAInterieure t) {
            b.typeAchat(t.getTypeAchat())
                    .numeroFacture(t.getNumeroFacture())
                    .numerosFacture(t.numerosFactureEffectifs())
                    .dateFacture(t.getDateFacture())
                    .montantTVAInterieure(t.getMontantTVA())
                    .numeroDecompte(t.getNumeroDecompte())
                    .tvaDeductibleUtilisee(t.getTvaDeductibleUtilisee())
                    .tvaNette(t.getTvaNette())
                    .creditInterieurUtilise(t.getCreditInterieurUtilise())
                    .paiementEntreprise(t.getPaiementEntreprise())
                    .reportANouveau(t.getReportANouveau())
                    .soldeTVAAvant(t.getSoldeTVAAvant())
                    .soldeTVAApres(t.getSoldeTVAApres())
                    .quittanceDgi(quittanceDgiRepository.findByUtilisationCreditId(t.getId())
                            .map(UtilisationCreditOperations::toQuittanceDgiDto)
                            .orElse(null));
        }

        return b.build();
    }

}
