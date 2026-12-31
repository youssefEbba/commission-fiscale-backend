package mr.gov.finances.sgci.service;

import mr.gov.finances.sgci.web.exception.ApiErrorCode;
import mr.gov.finances.sgci.web.exception.ApiException;

import lombok.RequiredArgsConstructor;
import mr.gov.finances.sgci.domain.convention.ConventionDisponibilitePolicy;
import mr.gov.finances.sgci.domain.entity.AutoriteContractante;
import mr.gov.finances.sgci.domain.entity.Convention;
import mr.gov.finances.sgci.domain.entity.DemandeCorrection;
import mr.gov.finances.sgci.domain.entity.DocumentMarche;
import mr.gov.finances.sgci.domain.entity.Marche;
import mr.gov.finances.sgci.domain.entity.MarcheDelegue;
import mr.gov.finances.sgci.domain.entity.Utilisateur;
import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.domain.enums.StatutDemande;
import mr.gov.finances.sgci.domain.enums.StatutMarche;
import mr.gov.finances.sgci.domain.enums.TypeDocumentMarche;
import mr.gov.finances.sgci.repository.ConventionRepository;
import mr.gov.finances.sgci.repository.DemandeCorrectionRepository;
import mr.gov.finances.sgci.repository.DocumentMarcheRepository;
import mr.gov.finances.sgci.repository.MarcheDelegueRepository;
import mr.gov.finances.sgci.repository.MarcheRepository;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.security.EffectiveIdentityService;
import mr.gov.finances.sgci.web.dto.CreateMarcheRequest;
import mr.gov.finances.sgci.web.dto.DocumentMarcheDto;
import mr.gov.finances.sgci.web.dto.MarcheDemandeCorrectionStatusDto;
import mr.gov.finances.sgci.web.dto.MarcheDto;
import mr.gov.finances.sgci.web.dto.UpdateMarcheRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.Map;
import java.time.Instant;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class MarcheService {

    private final MarcheRepository marcheRepository;
    private final MarcheDelegueRepository marcheDelegueRepository;
    private final DemandeCorrectionRepository demandeRepository;
    private final mr.gov.finances.sgci.repository.CertificatCreditRepository certificatCreditRepository;
    private final ConventionRepository conventionRepository;
    private final mr.gov.finances.sgci.repository.AutoriteContractanteRepository autoriteRepository;
    private final UtilisateurRepository utilisateurRepository;
    private final DocumentMarcheRepository documentMarcheRepository;
    private final MinioService minioService;
    private final ReferenceSequenceGenerator referenceSequenceGenerator;
    private final EffectiveIdentityService effectiveIdentityService;

    @Transactional(readOnly = true)
    public MarcheDto findById(Long id, AuthenticatedUser user) {
        return marcheRepository.findById(id)
                .filter(m -> canAccessMarche(m, user))
                .map(this::toDto)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Marché non trouvé: " + id));
    }

    @Transactional(readOnly = true)
    public MarcheDto findByDemandeCorrection(Long demandeCorrectionId, AuthenticatedUser user) {
        return marcheRepository.findByDemandeCorrectionId(demandeCorrectionId)
                .filter(m -> canAccessMarche(m, user))
                .map(this::toDto)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Marché non trouvé pour la correction: " + demandeCorrectionId));
    }

    @Transactional(readOnly = true)
    public MarcheDemandeCorrectionStatusDto getActiveDemandeCorrectionStatus(Long marcheId, AuthenticatedUser user) {
        Marche marche = marcheRepository.findById(marcheId)
                .filter(m -> canAccessMarche(m, user))
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Marché non trouvé: " + marcheId));

        DemandeCorrection demande = marche.getDemandeCorrection();
        boolean active = demande != null && demande.getStatut() != StatutDemande.ANNULEE;
        return MarcheDemandeCorrectionStatusDto.builder()
                .marcheId(marche.getId())
                .hasActiveDemandeCorrection(active)
                .demandeCorrectionId(demande != null ? demande.getId() : null)
                .demandeCorrectionStatut(demande != null ? demande.getStatut() : null)
                .build();
    }

    /**
     * Le dernier marché ajouté en tête de liste.
     *
     * <p>L'identifiant, et non une date : il est attribué dans l'ordre d'insertion et ne manque
     * jamais — et le marché n'a pas de date de création. Le tri se fait ici, au moment de rendre
     * la liste, pour couvrir d'un seul coup tous les chemins de lecture — périmètre de chaque
     * rôle, recherche, filtres.
     */
    private static final java.util.Comparator<Marche> PLUS_RECENT_D_ABORD =
            java.util.Comparator.comparing(Marche::getId,
                    java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder()));

    @Transactional(readOnly = true)
    public List<MarcheDto> findAll(AuthenticatedUser user) {
        if (user == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }

        Utilisateur u = utilisateurRepository.findById(user.getUserId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisateur non trouvé"));
        // Le rôle du jeton : en relais, il porte le rôle représenté. Celui du compte en base,
        // « commission_relais », tombait dans la branche des directions et ouvrait tous les marchés.
        Role role = user.getRole();

        if (role == Role.AUTORITE_CONTRACTANTE) {
            return marcheRepository.findAllByAutoriteContractanteId(requireAutoriteEffective(user, u))
                    .stream()
                    .sorted(PLUS_RECENT_D_ABORD)
                    .map(this::toDto)
                    .collect(Collectors.toList());
        }

        if (role == Role.AUTORITE_UPM || role == Role.AUTORITE_UEP) {
            return marcheRepository.findAllByConventionAutoriteContractanteIdAndDelegueId(
                            requireAutoriteEffective(user, u), u.getId())
                    .stream()
                    .sorted(PLUS_RECENT_D_ABORD)
                    .map(this::toDto)
                    .collect(Collectors.toList());
        }

        return marcheRepository.findAll().stream()
                .sorted(PLUS_RECENT_D_ABORD)
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    /**
     * Recherche par numéro ou intitulé (périmètre AC pour AC/délégués ; sinon filtré par {@link #canAccessMarche}).
     */
    @Transactional(readOnly = true)
    public List<MarcheDto> searchMarches(String q, AuthenticatedUser user) {
        if (user == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        if (q == null || q.isBlank()) {
            return findAll(user);
        }
        String trimmed = q.trim();
        Utilisateur u = utilisateurRepository.findById(user.getUserId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisateur non trouvé"));

        List<Marche> candidates;
        Long acId = estAutorite(user.getRole())
                ? effectiveIdentityService.resolveAutoriteContractanteId(user, u) : null;
        if (acId != null) {
            candidates = marcheRepository.searchByAcAndNumeroOrIntitule(acId, trimmed);
        } else {
            candidates = marcheRepository.searchByNumeroOrIntitule(trimmed);
        }

        return candidates.stream()
                .filter(m -> canAccessMarche(m, user))
                .sorted(PLUS_RECENT_D_ABORD)
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<MarcheDto> findMarchesForDelegue(Long delegueId, AuthenticatedUser user) {
        Long acId = requireAutoritePrincipale(user);
        Utilisateur delegue = utilisateurRepository.findById(delegueId)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Délégué non trouvé: " + delegueId));
        assertDelegueForAutoriteContractante(delegue, acId);
        return marcheRepository.findAllByDelegueIdAndAutoriteContractanteId(delegueId, acId).stream()
                .sorted(PLUS_RECENT_D_ABORD)
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    /**
     * Remplace l'ensemble des rattachements du délégué aux marchés de l'AC par la liste fournie.
     */
    @Transactional
    public List<MarcheDto> syncDelegueMarches(Long delegueId, List<Long> marcheIds, AuthenticatedUser user) {
        Set<Long> desired = marcheIds == null ? Set.of() : marcheIds.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
        Set<Long> initialIds = findMarchesForDelegue(delegueId, user).stream()
                .map(MarcheDto::getId)
                .collect(Collectors.toSet());
        for (Long mid : new ArrayList<>(initialIds)) {
            if (!desired.contains(mid)) {
                removeDelegue(mid, delegueId, user);
            }
        }
        for (Long mid : desired) {
            if (!initialIds.contains(mid)) {
                addDelegue(mid, delegueId, user);
            }
        }
        return findMarchesForDelegue(delegueId, user);
    }

    /**
     * L'appelant agit comme autorité contractante principale ; renvoie l'autorité pour laquelle il agit.
     *
     * <p>Ce contrôle était écrit cinq fois, et lisait chaque fois le rôle et l'autorité <em>du compte
     * en base</em>. En relais, ce compte est « commission_relais », sans autorité : la gestion des
     * délégués lui était refusée alors qu'il représentait bien une autorité. Le rôle se lit dans le
     * jeton, qui porte le rôle représenté, et l'autorité dans l'identité effective.
     */
    private Long requireAutoritePrincipale(AuthenticatedUser user) {
        if (user == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        if (user.getRole() != Role.AUTORITE_CONTRACTANTE) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Action réservée à l'autorité contractante");
        }
        Utilisateur enBase = utilisateurRepository.findById(user.getUserId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisateur non trouvé"));
        return requireAutoriteEffective(user, enBase);
    }

    /** L'autorité pour laquelle agit cet utilisateur : la sienne, ou celle qu'il représente en relais. */
    private Long requireAutoriteEffective(AuthenticatedUser user, Utilisateur enBase) {
        Long acId = effectiveIdentityService.resolveAutoriteContractanteId(user, enBase);
        if (acId == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Aucune autorité contractante liée à l'utilisateur");
        }
        return acId;
    }

    private static boolean estAutorite(Role role) {
        return role == Role.AUTORITE_CONTRACTANTE || role == Role.AUTORITE_UPM || role == Role.AUTORITE_UEP;
    }

    private void assertDelegueForAutoriteContractante(Utilisateur delegue, Long acId) {
        if (delegue.getAutoriteContractante() == null
                || !delegue.getAutoriteContractante().getId().equals(acId)) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le délégué n'appartient pas à votre autorité contractante");
        }
        if (delegue.getRole() != Role.AUTORITE_UPM && delegue.getRole() != Role.AUTORITE_UEP) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "L'utilisateur ciblé n'est pas un délégué");
        }
    }

    @Transactional
    public MarcheDto assignDelegue(Long marcheId, Long delegueId, AuthenticatedUser user) {
        if (user == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        Long acId = requireAutoritePrincipale(user);

        Marche marche = marcheRepository.findById(marcheId)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Marché non trouvé: " + marcheId));

        Long marcheAcId = marche.autoriteEffective() != null ? marche.autoriteEffective().getId() : null;

        if (marcheAcId == null || !marcheAcId.equals(acId)) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé: marché hors périmètre de votre autorité contractante",
                    Map.of("marcheId", marcheId, "code", "MARCHE_HORS_PERIMETRE_AC"));
        }

        Utilisateur delegue = null;
        if (delegueId != null) {
            delegue = utilisateurRepository.findById(delegueId)
                    .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Délégué non trouvé: " + delegueId));
            if (delegue.getAutoriteContractante() == null
                    || !delegue.getAutoriteContractante().getId().equals(acId)) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le délégué n'appartient pas à votre autorité contractante");
            }
            if (delegue.getRole() != Role.AUTORITE_UPM && delegue.getRole() != Role.AUTORITE_UEP) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le rôle du délégué est invalide");
            }
        }

        if (delegue == null) {
            clearDelegues(marche);
            marche = marcheRepository.save(marche);
            return toDto(marche);
        }

        addDelegue(marche, delegue);
        marche = marcheRepository.save(marche);
        return toDto(marche);
    }

    @Transactional
    public DocumentMarcheDto uploadDocument(Long marcheId, TypeDocumentMarche type, MultipartFile file,
                                            AuthenticatedUser user) throws java.io.IOException {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le fichier est vide");
        }
        Marche marche = marcheRepository.findById(marcheId)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Marché non trouvé: " + marcheId));
        assertAccesMarche(marche, user);
        assertMarcheEditableForDocuments(marche);

        String originalFilename = file.getOriginalFilename();
        String fileUrl = minioService.uploadFile(file);

        DocumentMarche doc = DocumentMarche.builder()
                .type(type)
                .nomFichier(originalFilename != null ? originalFilename : file.getName())
                .chemin(fileUrl)
                .dateUpload(Instant.now())
                .taille(file.getSize())
                .marche(marche)
                .build();
        doc = documentMarcheRepository.save(doc);
        return toDto(doc);
    }

    @Transactional
    public DocumentMarcheDto replaceDocument(Long marcheId, Long documentId, MultipartFile file,
                                             AuthenticatedUser user) throws java.io.IOException {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le fichier est vide");
        }
        Marche marche = marcheRepository.findById(marcheId)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Marché non trouvé: " + marcheId));
        assertAccesMarche(marche, user);
        assertMarcheEditableForDocuments(marche);
        DocumentMarche doc = documentMarcheRepository.findByIdAndMarcheId(documentId, marcheId)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Document marché non trouvé: " + documentId));

        String originalFilename = file.getOriginalFilename();
        String fileUrl = minioService.uploadFile(file);
        doc.setNomFichier(originalFilename != null ? originalFilename : file.getName());
        doc.setChemin(fileUrl);
        doc.setDateUpload(Instant.now());
        doc.setTaille(file.getSize());
        doc = documentMarcheRepository.save(doc);
        return toDto(doc);
    }

    @Transactional
    public void deleteDocument(Long marcheId, Long documentId, AuthenticatedUser user) {
        Marche marche = marcheRepository.findById(marcheId)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Marché non trouvé: " + marcheId));
        assertAccesMarche(marche, user);
        assertMarcheEditableForDocuments(marche);
        DocumentMarche doc = documentMarcheRepository.findByIdAndMarcheId(documentId, marcheId)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Document marché non trouvé: " + documentId));
        documentMarcheRepository.delete(doc);
    }

    @Transactional(readOnly = true)
    public List<DocumentMarcheDto> findDocuments(Long marcheId, AuthenticatedUser user) {
        assertAccesMarche(marcheRepository.findById(marcheId)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND,
                        "Marché non trouvé: " + marcheId)), user);
        return documentMarcheRepository.findByMarcheId(marcheId).stream()
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    @Transactional
    public MarcheDto addDelegue(Long marcheId, Long delegueId, AuthenticatedUser user) {
        if (user == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        Long acId = requireAutoritePrincipale(user);

        Marche marche = marcheRepository.findById(marcheId)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Marché non trouvé: " + marcheId));

        Long marcheAcId = marche.autoriteEffective() != null ? marche.autoriteEffective().getId() : null;

        if (marcheAcId == null || !marcheAcId.equals(acId)) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé: marché hors périmètre de votre autorité contractante");
        }

        Utilisateur delegue = utilisateurRepository.findById(delegueId)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Délégué non trouvé: " + delegueId));
        if (delegue.getAutoriteContractante() == null
                || !delegue.getAutoriteContractante().getId().equals(acId)) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le délégué n'appartient pas à votre autorité contractante");
        }
        if (delegue.getRole() != Role.AUTORITE_UPM && delegue.getRole() != Role.AUTORITE_UEP) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le rôle du délégué est invalide");
        }

        addDelegue(marche, delegue);
        marche = marcheRepository.save(marche);
        return toDto(marche);
    }

    @Transactional
    public MarcheDto removeDelegue(Long marcheId, Long delegueId, AuthenticatedUser user) {
        if (user == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        Long acId = requireAutoritePrincipale(user);

        Marche marche = marcheRepository.findById(marcheId)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Marché non trouvé: " + marcheId));

        Long marcheAcId = marche.autoriteEffective() != null ? marche.autoriteEffective().getId() : null;

        if (marcheAcId == null || !marcheAcId.equals(acId)) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé: marché hors périmètre de votre autorité contractante");
        }

        MarcheDelegue link = marcheDelegueRepository.findByMarcheIdAndDelegueId(marcheId, delegueId)
                .orElseThrow(() -> ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Délégué non affecté à ce marché"));
        marche.getDelegues().removeIf(md -> Objects.equals(md.getId(), link.getId()));
        marche = marcheRepository.save(marche);
        return toDto(marche);
    }

    private void addDelegue(Marche marche, Utilisateur delegue) {
        if (marche == null || marche.getId() == null || delegue == null || delegue.getId() == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Données invalides pour l'affectation du délégué");
        }
        boolean exists = marcheDelegueRepository.existsByMarcheIdAndDelegueId(marche.getId(), delegue.getId());
        if (exists) {
            return;
        }
        MarcheDelegue link = MarcheDelegue.builder()
                .marche(marche)
                .delegue(delegue)
                .build();
        marche.getDelegues().add(link);
    }

    private void clearDelegues(Marche marche) {
        if (marche == null) {
            return;
        }
        marche.getDelegues().clear();
    }

    @Transactional
    public MarcheDto create(CreateMarcheRequest request, AuthenticatedUser user) {
        if (user == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }

        Utilisateur u = utilisateurRepository.findById(user.getUserId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisateur non trouvé"));

        Convention convention = conventionRepository.findById(request.getConventionId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Convention non trouvée: " + request.getConventionId()));
        String refusConvention = ConventionDisponibilitePolicy.motifRefusRattachement(convention);
        if (refusConvention != null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, refusConvention);
        }

        DemandeCorrection demande = null;
        if (request.getDemandeCorrectionId() != null) {
            demande = demandeRepository.findById(request.getDemandeCorrectionId())
                    .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Demande de correction non trouvée: " + request.getDemandeCorrectionId()));

            if (demande.getConvention() == null || demande.getConvention().getId() == null) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "La correction n'est rattachée à aucune convention");
            }
            if (!demande.getConvention().getId().equals(convention.getId())) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "La correction n'appartient pas à la convention sélectionnée");
            }

            if (marcheRepository.findByDemandeCorrectionId(request.getDemandeCorrectionId()).isPresent()) {
                throw ApiException.conflict(ApiErrorCode.CONFLICT, "Un marché existe déjà pour cette correction",
                        Map.of("demandeCorrectionId", request.getDemandeCorrectionId(), "code", "MARCHE_DEJA_LIE_CORRECTION"));
            }
        }

        // Le rôle du jeton, pas celui du compte : en relais, le compte est « commission_relais » et
        // échappait à ce contrôle, ce qui permettait de créer un marché sur la convention de
        // n'importe quelle autorité.
        List<Convention> conventions = resoudreConventions(convention, request.getConventionIds());
        AutoriteContractante porteuse = convention.getAutoriteContractante();
        if (estAutorite(user.getRole())) {
            Long acId = requireAutoriteEffective(user, u);
            // Chaque convention doit concerner l'autorité : reliée, ou créée par elle. Une seule qui
            // ne la concerne pas suffirait à loger son marché chez une autre autorité.
            for (Convention c : conventions) {
                if (!c.concerne(acId)) {
                    throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED,
                            "Accès refusé: convention " + c.getReference() + " hors périmètre de votre autorité contractante");
                }
            }
            porteuse = autoriteRepository.findById(acId).orElse(porteuse);
        }

        Marche marche = Marche.builder()
                .numeroMarche(request.getNumeroMarche())
                .reference(referenceSequenceGenerator.next(ReferenceSequenceGenerator.PREFIX_MARCHE))
                .intitule(request.getIntitule())
                .dateSignature(request.getDateSignature())
                .montantContratHt(request.getMontantContratHt())
                .montantContratTtc(request.getMontantContratTtc())
                .montantCreditImpot(request.getMontantCreditImpot())
                .dureeExecution(request.getDureeExecution())
                .statut(request.getStatut())
                .typeMarche(request.getTypeMarche())
                .convention(convention)
                .autoriteContractante(porteuse)
                .demandeCorrection(demande)
                .build();
        MontantsContrat.completerEtVerifier(marche);
        marche.getConventions().addAll(conventions);

        if (user.getRole() == Role.AUTORITE_UPM || user.getRole() == Role.AUTORITE_UEP) {
            MarcheDelegue link = MarcheDelegue.builder()
                    .marche(marche)
                    .delegue(u)
                    .build();
            marche.getDelegues().add(link);
        }
        marche = marcheRepository.save(marche);
        return toDto(marche);
    }

    @Transactional
    public MarcheDto update(Long id, UpdateMarcheRequest request, AuthenticatedUser user) {
        Marche marche = marcheRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Marché non trouvé: " + id));
        assertAccesMarche(marche, user);
        if (marche.getStatut() == StatutMarche.CLOTURE && request.getStatut() != StatutMarche.CLOTURE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Marché clôturé: changement de statut interdit");
        }
        if (marche.getStatut() == StatutMarche.ANNULE && request.getStatut() != StatutMarche.ANNULE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Marché annulé: changement de statut interdit");
        }
        // Les deux contrôles ci-dessus ne gardaient que le *changement de statut* : sur un marché
        // clôturé, le numéro, la date de signature et le montant du contrat se réécrivaient encore.
        // Or la date de signature conditionne le déclenchement de la mise en place du certificat
        // (assertMiseEnPlaceTrigger), et les documents du même marché étaient, eux, déjà verrouillés
        // par assertMarcheEditableForDocuments. Le verrou existait pour les pièces et manquait pour
        // les données qu'elles justifient.
        assertMarcheEditableForDonnees(marche);
        // L'intitulé est obligatoire à la création. En modification il ne l'est pas, pour que les
        // marchés antérieurs à cette règle restent éditables — mais on n'en efface pas un existant.
        if (marche.getIntitule() != null && !marche.getIntitule().isBlank()
                && (request.getIntitule() == null || request.getIntitule().isBlank())) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "L'intitulé ne peut pas être effacé");
        }
        marche.setNumeroMarche(request.getNumeroMarche());
        marche.setIntitule(request.getIntitule());
        marche.setDateSignature(request.getDateSignature());
        marche.setMontantContratHt(request.getMontantContratHt());
        marche.setMontantContratTtc(request.getMontantContratTtc());
        marche.setMontantCreditImpot(request.getMontantCreditImpot());
        MontantsContrat.completerEtVerifier(marche);
        marche.setStatut(request.getStatut());
        // Comme pour l'intitulé : on accepte de renseigner un type absent, jamais d'effacer celui
        // qui est déjà posé. Une modification partielle ne doit pas vider un champ qu'elle ignore.
        if (request.getTypeMarche() != null) {
            marche.setTypeMarche(request.getTypeMarche());
        }
        if (request.getDureeExecution() != null) {
            marche.setDureeExecution(request.getDureeExecution().isBlank() ? null : request.getDureeExecution().trim());
        }
        if (request.getConventionIds() != null) {
            changerConventions(marche, request.getConventionIds(), user);
        }
        marche = marcheRepository.save(marche);
        return toDto(marche);
    }

    /**
     * Annule un marché, sans toucher à ses autres données.
     *
     * <p>L'écran envoyait le seul statut à {@code PUT /marches/{id}}, qui exige le numéro et le
     * montant : l'annulation échouait toujours sur « Validation échouée » (recette, R41).
     *
     * <p>Un marché qui porte une demande de correction en cours d'instruction, ou un crédit ouvert ou
     * en cours de mise en place, ne s'annule pas : il faut d'abord annuler la demande ou clôturer le
     * crédit, sinon ils resteraient rattachés à un marché annulé.
     */
    @Transactional
    public MarcheDto annuler(Long id, AuthenticatedUser user) {
        Marche marche = marcheRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Marché non trouvé: " + id));
        assertAccesMarche(marche, user);
        if (marche.getStatut() == StatutMarche.ANNULE) {
            return toDto(marche);
        }
        assertMarcheEditableForDonnees(marche);
        DemandeCorrection demande = marche.getDemandeCorrection();
        if (demande != null && demande.getStatut() != StatutDemande.ANNULEE
                && demande.getStatut() != StatutDemande.REJETEE
                && demande.getStatut() != StatutDemande.ADOPTEE
                && demande.getStatut() != StatutDemande.NOTIFIEE) {
            throw ApiException.conflict(ApiErrorCode.MARCHE_DEMANDE_ACTIVE,
                    "Ce marché porte une demande de correction en cours d'instruction : annulez d'abord la demande.");
        }
        if (certificatCreditRepository.existsCreditActifSurMarche(marche.getId())) {
            throw ApiException.conflict(ApiErrorCode.STATUT_INCOMPATIBLE,
                    "Un crédit d'impôt est ouvert ou en cours de mise en place sur ce marché : il se clôture, le marché ne s'annule pas.");
        }
        marche.setStatut(StatutMarche.ANNULE);
        return toDto(marcheRepository.save(marche));
    }

    /**
     * Les conventions d'un marché, la principale en tête : celles demandées, ou la seule principale.
     * Toutes doivent exister et être ouvertes aux nouveaux rattachements.
     */
    private List<Convention> resoudreConventions(Convention principale, List<Long> conventionIds) {
        List<Convention> out = new java.util.ArrayList<>();
        out.add(principale);
        if (conventionIds != null) {
            for (Long id : conventionIds) {
                if (id == null || out.stream().anyMatch(c -> id.equals(c.getId()))) {
                    continue;
                }
                Convention c = conventionRepository.findById(id)
                        .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Convention non trouvée: " + id));
                String refus = ConventionDisponibilitePolicy.motifRefusRattachement(c);
                if (refus != null) {
                    throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                            refus + " (" + c.getReference() + ")");
                }
                out.add(c);
            }
        }
        return out;
    }

    /**
     * Change les conventions d'un marché : le Président et l'administrateur seulement (décision de
     * l'équipe, octobre 2026). La première devient la principale.
     */
    private void changerConventions(Marche marche, List<Long> conventionIds, AuthenticatedUser user) {
        Role role = user != null ? user.getRole() : null;
        if (role != Role.PRESIDENT && role != Role.ADMIN_SI) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Seuls le Président et l'administrateur modifient les conventions d'un marché");
        }
        List<Long> ids = conventionIds.stream().filter(Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED, "Un marché garde au moins une convention");
        }
        Convention principale = conventionRepository.findById(ids.get(0))
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Convention non trouvée: " + ids.get(0)));
        List<Convention> conventions = new java.util.ArrayList<>();
        conventions.add(principale);
        for (Long id : ids.subList(1, ids.size())) {
            conventions.add(conventionRepository.findById(id)
                    .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Convention non trouvée: " + id)));
        }
        if (marche.getDemandeCorrection() != null && marche.getDemandeCorrection().getConvention() != null
                && conventions.stream().noneMatch(c -> c.getId().equals(marche.getDemandeCorrection().getConvention().getId()))) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "La convention de la demande de correction liée doit rester parmi celles du marché");
        }
        if (marche.getAutoriteContractante() == null) {
            marche.setAutoriteContractante(marche.autoriteEffective());
        }
        marche.setConvention(principale);
        marche.getConventions().clear();
        marche.getConventions().addAll(conventions);
    }

    private MarcheDto toDto(Marche marche) {
        AutoriteContractante porteuse = marche.autoriteEffective();
        return MarcheDto.builder()
                .id(marche.getId())
                .conventionId(marche.getConvention() != null ? marche.getConvention().getId() : null)
                .conventionIds(marche.conventionsLiees().stream().map(Convention::getId).toList())
                .autoriteContractanteId(porteuse != null ? porteuse.getId() : null)
                .autoriteContractanteNom(porteuse != null ? porteuse.getNom() : null)
                .demandeCorrectionId(marche.getDemandeCorrection() != null ? marche.getDemandeCorrection().getId() : null)
                .numeroMarche(marche.getNumeroMarche())
                .reference(marche.getReference())
                .intitule(marche.getIntitule())
                .dateSignature(marche.getDateSignature())
                .montantContratHt(marche.getMontantContratHt())
                .montantContratTtc(marche.getMontantContratTtc())
                .montantCreditImpot(marche.getMontantCreditImpot())
                .dureeExecution(marche.getDureeExecution())
                .statut(marche.getStatut())
                .typeMarche(marche.getTypeMarche())
                .delegueIds(marche.getDelegues() != null
                        ? marche.getDelegues().stream()
                        .map(md -> md.getDelegue() != null ? md.getDelegue().getId() : null)
                        .filter(Objects::nonNull)
                        .distinct()
                        .collect(Collectors.toList())
                        : List.of())
                .build();
    }

    /**
     * Le marché est-il dans le périmètre de cet utilisateur ? Sinon, 403.
     *
     * <p>Le pendant écrivain de {@link #canAccessMarche}, qui ne servait qu'aux lectures. L'écriture
     * n'appliquait aucun périmètre : {@code update} et les quatre méthodes de pièces ne recevaient
     * pas d'utilisateur, et {@code marche.manage} est détenu par les trois rôles d'autorité
     * contractante. Chacune pouvait donc réécrire par identifiant le marché de n'importe quelle
     * autre. Le même prédicat sert ici, délibérément : deux périmètres écrits séparément finissent
     * toujours par diverger, et c'est alors la version écrivain que personne ne relit.
     */
    private void assertAccesMarche(Marche marche, AuthenticatedUser user) {
        if (user == null || user.getRole() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        if (!canAccessMarche(marche, user)) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED,
                    "Accès refusé : marché hors périmètre");
        }
    }

    private boolean canAccessMarche(Marche marche, AuthenticatedUser user) {
        if (user == null) {
            return false;
        }
        Utilisateur u = utilisateurRepository.findById(user.getUserId()).orElse(null);
        if (u == null) {
            return false;
        }
        // Rôle du jeton et autorité effective. Lus sur le compte en base, ils donnaient au relais
        // le rôle « commission_relais », qui tombait sur le « return true » final : en agissant
        // pour une autorité, il lisait — et, depuis que ce prédicat garde aussi l'écriture,
        // modifiait — les marchés de toutes les autres.
        Role role = user.getRole();

        if (role == Role.AUTORITE_UPM || role == Role.AUTORITE_UEP) {
            return marche.getDelegues() != null && marche.getDelegues().stream()
                    .anyMatch(md -> md.getDelegue() != null && Objects.equals(md.getDelegue().getId(), u.getId()));
        }

        if (role == Role.AUTORITE_CONTRACTANTE) {
            Long acId = effectiveIdentityService.resolveAutoriteContractanteId(user, u);
            if (acId == null) {
                return false;
            }
            // L'autorité qui porte le marché, et non celle de la convention : une convention relie
            // désormais plusieurs autorités, qui ne voient pas pour autant les marchés des autres.
            AutoriteContractante porteuse = marche.autoriteEffective();
            return porteuse != null && acId.equals(porteuse.getId());
        }

        return true;
    }

    private DocumentMarcheDto toDto(DocumentMarche d) {
        return DocumentMarcheDto.builder()
                .id(d.getId())
                .type(d.getType())
                .nomFichier(d.getNomFichier())
                .chemin(d.getChemin())
                .dateUpload(d.getDateUpload())
                .taille(d.getTaille())
                .build();
    }

    /** Le pendant données de {@link #assertMarcheEditableForDocuments}, avec les mêmes stades. */
    private void assertMarcheEditableForDonnees(Marche marche) {
        if (marche.getStatut() == StatutMarche.CLOTURE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Modification interdite: marché clôturé");
        }
        if (marche.getStatut() == StatutMarche.ANNULE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Modification interdite: marché annulé");
        }
    }

    private void assertMarcheEditableForDocuments(Marche marche) {
        if (marche.getStatut() == StatutMarche.CLOTURE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Modification des documents interdite: marché clôturé");
        }
        if (marche.getStatut() == StatutMarche.ANNULE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Modification des documents interdite: marché annulé");
        }
    }
}
