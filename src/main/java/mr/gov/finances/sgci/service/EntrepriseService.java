package mr.gov.finances.sgci.service;

import mr.gov.finances.sgci.domain.entity.SecteurActivite;
import mr.gov.finances.sgci.domain.enums.CategorieEntreprise;
import mr.gov.finances.sgci.repository.SecteurActiviteRepository;

import mr.gov.finances.sgci.web.exception.ApiErrorCode;
import mr.gov.finances.sgci.web.exception.ApiException;

import lombok.RequiredArgsConstructor;
import mr.gov.finances.sgci.domain.entity.Entreprise;
import mr.gov.finances.sgci.domain.enums.AuditAction;
import mr.gov.finances.sgci.repository.EntrepriseRepository;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.security.EffectiveIdentityService;
import mr.gov.finances.sgci.web.dto.EntrepriseDto;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class EntrepriseService {

    private final EntrepriseRepository repository;
    private final SecteurActiviteRepository secteurActiviteRepository;
    private final UtilisateurRepository utilisateurRepository;
    private final EffectiveIdentityService effectiveIdentityService;
    private final AuditService auditService;
    private final mr.gov.finances.sgci.service.archive.RattachementArchiveService rattachementArchiveService;

    @Transactional(readOnly = true)
    public List<EntrepriseDto> findAll() {
        return repository.findAll().stream().map(this::toDto).collect(Collectors.toList());
    }

    /**
     * L'annuaire des entreprises, NIF compris, est réservé aux agents. Une entreprise n'y voit que
     * la sienne, même si son rôle a reçu le droit de consulter la liste (recette, R29).
     */
    @Transactional(readOnly = true)
    public List<EntrepriseDto> findAll(AuthenticatedUser user) {
        if (user == null || (user.getRole() != mr.gov.finances.sgci.domain.enums.Role.ENTREPRISE
                && user.getRole() != mr.gov.finances.sgci.domain.enums.Role.SOUS_TRAITANT)) {
            return findAll();
        }
        Long entrepriseId = effectiveIdentityService.resolveEntrepriseId(
                user, utilisateurRepository.findById(user.getUserId()).orElse(null));
        return entrepriseId == null ? List.of()
                : repository.findById(entrepriseId).map(this::toDto).map(List::of).orElse(List.of());
    }

    @Transactional(readOnly = true)
    public EntrepriseDto findById(Long id, AuthenticatedUser user) {
        assertCanViewEntreprise(id, user);
        return repository.findById(id).map(this::toDto).orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Entreprise non trouvée: " + id));
    }

    @Transactional(readOnly = true)
    public EntrepriseDto findMyEntreprise(AuthenticatedUser user) {
        if (user == null || user.getUserId() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        Long entrepriseId = effectiveIdentityService.resolveEntrepriseId(
                user,
                utilisateurRepository.findById(user.getUserId()).orElse(null)
        );
        if (entrepriseId == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Aucune entreprise liée à l'utilisateur");
        }
        return findById(entrepriseId, user);
    }

    @Transactional
    public EntrepriseDto create(EntrepriseDto dto) {
        assertIdentificationCoherente(dto);
        assertNifLibre(dto.getNif(), null);
        Entreprise entity = Entreprise.builder()
                .raisonSociale(dto.getRaisonSociale())
                .nomCommercial(dto.getNomCommercial())
                .activite(dto.getActivite())
                .autre(dto.getAutre())
                .nif(nifPropre(dto.getNif()))
                .adresse(dto.getAdresse())
                .situationFiscale(dto.getSituationFiscale())
                .entrepriseEtrangere(dto.isEntrepriseEtrangere())
                .registreCommerceEtranger(dto.getRegistreCommerceEtranger())
                .categorie(dto.getCategorie() != null ? dto.getCategorie() : CategorieEntreprise.NON_RENSEIGNEE)
                .secteur(secteur(dto.getSecteurId()))
                .build();
        entity = repository.save(entity);
        EntrepriseDto result = toDto(entity);
        auditService.log(AuditAction.CREATE, "Entreprise", String.valueOf(entity.getId()), result);
        rattachementArchiveService.rattacherParNif(entity);
        return result;
    }

    @Transactional
    public EntrepriseDto update(Long id, EntrepriseDto dto) {
        Entreprise entity = repository.findById(id).orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Entreprise non trouvée: " + id));
        assertIdentificationCoherente(dto);
        assertNifLibre(dto.getNif(), id);
        entity.setRaisonSociale(dto.getRaisonSociale());
        entity.setNomCommercial(dto.getNomCommercial());
        entity.setActivite(dto.getActivite());
        entity.setAutre(dto.getAutre());
        entity.setNif(nifPropre(dto.getNif()));
        entity.setAdresse(dto.getAdresse());
        entity.setSituationFiscale(dto.getSituationFiscale());
        entity.setEntrepriseEtrangere(dto.isEntrepriseEtrangere());
        entity.setRegistreCommerceEtranger(dto.getRegistreCommerceEtranger());
        // Un formulaire qui n'envoie ni catégorie ni secteur ne doit pas effacer ce qui est saisi.
        if (dto.getCategorie() != null) {
            entity.setCategorie(dto.getCategorie());
        }
        if (dto.getSecteurId() != null) {
            entity.setSecteur(secteur(dto.getSecteurId()));
        }
        entity = repository.save(entity);
        EntrepriseDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "Entreprise", String.valueOf(id), result);
        rattachementArchiveService.rattacherParNif(entity);
        return result;
    }

    /**
     * Règles d'identification :
     * <ul>
     *   <li>entreprise étrangère → NIF facultatif, {@code registreCommerceEtranger} obligatoire ;</li>
     *   <li>sinon → NIF obligatoire.</li>
     * </ul>
     * Les groupements sont gérés via l'entité {@code Groupement} (NIF = NIF du chef de file).
     */
    private void assertIdentificationCoherente(EntrepriseDto dto) {
        boolean nifRenseigne = dto.getNif() != null && !dto.getNif().isBlank();
        if (dto.isEntrepriseEtrangere()) {
            if (dto.getRegistreCommerceEtranger() == null || dto.getRegistreCommerceEtranger().isBlank()) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                        "Le registre de commerce étranger est obligatoire pour une entreprise étrangère");
            }
            return;
        }
        if (!nifRenseigne) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Le NIF est obligatoire pour une entreprise locale");
        }
    }

    /** Un NIF ne désigne qu'une entreprise, qu'on l'écrive avec ou sans zéros de tête. */
    private void assertNifLibre(String nif, Long sauf) {
        repository.rechercherParNif(nif).filter(e -> !e.getId().equals(sauf)).ifPresent(e -> {
            throw ApiException.conflict(ApiErrorCode.CONFLICT,
                    "Une entreprise avec ce NIF existe déjà : " + e.getRaisonSociale() + " (NIF " + e.getNif() + ")");
        });
    }

    private static String nifPropre(String nif) {
        return nif == null || nif.isBlank() ? null : nif.trim();
    }

    @Transactional
    public void deleteById(Long id) {
        if (!repository.existsById(id)) {
            throw ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Entreprise non trouvée: " + id);
        }
        auditService.log(AuditAction.DELETE, "Entreprise", String.valueOf(id), null);
        repository.deleteById(id);
    }

    private void assertCanViewEntreprise(Long entrepriseId, AuthenticatedUser user) {
        // Une entreprise n'ouvre que sa fiche, même si son rôle a reçu le droit de lister (27/12/2026).
        boolean externe = user != null && (user.getRole() == mr.gov.finances.sgci.domain.enums.Role.ENTREPRISE
                || user.getRole() == mr.gov.finances.sgci.domain.enums.Role.SOUS_TRAITANT);
        if (!externe && hasAuthority("entreprise.list")) {
            return;
        }
        if (user == null || user.getUserId() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        Long effectiveEntrepriseId = effectiveIdentityService.resolveEntrepriseId(
                user,
                utilisateurRepository.findById(user.getUserId()).orElse(null)
        );
        if (effectiveEntrepriseId != null && effectiveEntrepriseId.equals(entrepriseId)) {
            return;
        }
        throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé: entreprise hors périmètre");
    }

    private static boolean hasAuthority(String authority) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || authentication.getAuthorities() == null) {
            return false;
        }
        return authentication.getAuthorities().stream()
                .anyMatch(a -> authority.equals(a.getAuthority()));
    }

    private SecteurActivite secteur(Long secteurId) {
        if (secteurId == null) {
            return null;
        }
        return secteurActiviteRepository.findById(secteurId)
                .orElseThrow(() -> ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                        "Secteur d'activité inconnu : " + secteurId));
    }

    private EntrepriseDto toDto(Entreprise e) {
        return EntrepriseDto.builder()
                .id(e.getId())
                .raisonSociale(e.getRaisonSociale())
                .nomCommercial(e.getNomCommercial())
                .activite(e.getActivite())
                .autre(e.getAutre())
                .nif(e.getNif())
                .adresse(e.getAdresse())
                .situationFiscale(e.getSituationFiscale())
                .entrepriseEtrangere(e.isEntrepriseEtrangere())
                .registreCommerceEtranger(e.getRegistreCommerceEtranger())
                .categorie(e.getCategorie() != null ? e.getCategorie() : CategorieEntreprise.NON_RENSEIGNEE)
                .secteurId(e.getSecteur() != null ? e.getSecteur().getId() : null)
                .secteurLibelle(e.getSecteur() != null ? e.getSecteur().getLibelle() : null)
                .build();
    }
}
