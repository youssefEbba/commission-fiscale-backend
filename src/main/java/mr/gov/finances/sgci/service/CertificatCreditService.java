package mr.gov.finances.sgci.service;

import mr.gov.finances.sgci.domain.reference.FormatReference;
import mr.gov.finances.sgci.web.exception.ApiErrorCode;
import mr.gov.finances.sgci.web.exception.ApiException;

import lombok.RequiredArgsConstructor;
import mr.gov.finances.sgci.domain.entity.AutoriteContractante;
import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.Entreprise;
import mr.gov.finances.sgci.domain.entity.DemandeCorrection;
import mr.gov.finances.sgci.domain.entity.UtilisationCredit;
import mr.gov.finances.sgci.domain.enums.AuditAction;
import mr.gov.finances.sgci.domain.enums.NotificationType;
import mr.gov.finances.sgci.domain.enums.ProcessusDocument;
import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;
import mr.gov.finances.sgci.domain.enums.StatutDemande;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;
import mr.gov.finances.sgci.domain.enums.TypeUtilisation;
import mr.gov.finances.sgci.domain.modification.ChampDossier;
import mr.gov.finances.sgci.domain.modification.ModificationDossierPolicy;
import mr.gov.finances.sgci.domain.modification.Verdict;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.security.EffectiveIdentityService;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.DecisionCertificatCreditRepository;
import mr.gov.finances.sgci.repository.DemandeCorrectionRepository;
import mr.gov.finances.sgci.repository.DocumentCertificatCreditRepository;
import mr.gov.finances.sgci.repository.EntrepriseRepository;
import mr.gov.finances.sgci.repository.TvaDeductibleStockRepository;
import mr.gov.finances.sgci.repository.UtilisationCreditRepository;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
import mr.gov.finances.sgci.web.dto.AdminCorrectionCertificatRequest;
import mr.gov.finances.sgci.web.dto.AutoriteContractanteDto;
import mr.gov.finances.sgci.web.dto.CertificatCreditDto;
import mr.gov.finances.sgci.web.dto.CertificatCreditFicheDto;
import mr.gov.finances.sgci.web.dto.CertificatCreditJournalDto;
import mr.gov.finances.sgci.web.dto.CertificatUtilisationEligibilityDto;
import mr.gov.finances.sgci.web.dto.ConventionDto;
import mr.gov.finances.sgci.web.dto.CreateCertificatCreditRequest;
import mr.gov.finances.sgci.web.dto.EntrepriseDto;
import mr.gov.finances.sgci.web.dto.GroupementDto;
import mr.gov.finances.sgci.web.dto.MarcheDto;
import mr.gov.finances.sgci.web.dto.PageResponse;
import mr.gov.finances.sgci.web.dto.UpdateCertificatCreditMontantsRequest;
import mr.gov.finances.sgci.workflow.CertificatCreditWorkflow;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class CertificatCreditService {

    /** Tolérance MRU sur les totaux récap. (arrondis manuels). */
    private static final BigDecimal RECAP_TOLERANCE_MRU = new BigDecimal("1");

    private final CertificatCreditRepository repository;
    private final mr.gov.finances.sgci.repository.SousTraitanceRepository sousTraitanceRepository;
    private final DemandeCorrectionRepository demandeCorrectionRepository;
    private final EntrepriseRepository entrepriseRepository;
    private final UtilisateurRepository utilisateurRepository;
    private final UtilisationCreditRepository utilisationCreditRepository;
    private final UtilisationCreditService utilisationCreditService;
    private final DocumentCertificatCreditRepository documentCertificatCreditRepository;
    private final DecisionCertificatCreditRepository decisionCertificatCreditRepository;
    private final TvaDeductibleStockRepository tvaDeductibleStockRepository;
    private final CertificatCreditWorkflow workflow;
    private final AuditService auditService;
    private final WorkflowNotificationHelper workflowNotificationHelper;
    private final DocumentCertificatCreditService documentService;
    private final DocumentRequirementValidator requirementValidator;
    private final DossierGedService dossierGedService;
    private final EffectiveIdentityService effectiveIdentityService;
    private final UtilisationCreditEligibilityHelper utilisationEligibilityHelper;
    private final VisaRequirementResolver visaRequirementResolver;
    private final ReferenceSequenceGenerator referenceSequenceGenerator;
    private final NumerotationDossiersService numerotation;
    private final GroupementService groupementService;
    private final mr.gov.finances.sgci.repository.AvenantRepository avenantRepository;
    private final mr.gov.finances.sgci.domain.circuit.CircuitTresorActivation circuitTresorActivation;

    @Transactional(readOnly = true)
    public List<CertificatCreditDto> findAll(AuthenticatedUser user) {
        List<CertificatCredit> list = resolveCertificatList(user, null);
        return list.stream().map(this::toDto).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public CertificatCreditDto findById(Long id, AuthenticatedUser user) {
        CertificatCredit c = repository.findById(id).orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + id));
        if (user != null && !canAccessCertificat(id, user)) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé: certificat hors périmètre");
        }
        return toDto(c);
    }

    @Transactional(readOnly = true)
    public CertificatUtilisationEligibilityDto evaluateUtilisationEligibility(
            Long certificatId, TypeUtilisation type, AuthenticatedUser user) {
        if (type == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le type d'utilisation est obligatoire");
        }
        CertificatCredit c = repository.findById(certificatId)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + certificatId));
        if (user != null && !canAccessCertificat(certificatId, user)) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé: certificat hors périmètre");
        }
        return utilisationEligibilityHelper.evaluate(c, type, null);
    }

    /** Statuts considérés comme « mis en place » pour le journal des crédits. */
    private static final Set<StatutCertificat> STATUTS_MIS_EN_PLACE = EnumSet.of(
            StatutCertificat.OUVERT, StatutCertificat.MODIFIE, StatutCertificat.CLOTURE);

    /**
     * Recherche multi-critères des crédits d'impôt, dans le périmètre du rôle appelant, paginée.
     * Tous les critères sont optionnels et combinés en ET. Les critères texte sont insensibles à la casse (contient).
     */
    @Transactional(readOnly = true)
    public PageResponse<CertificatCreditDto> search(String nif, String entreprise, String numeroMarche,
                                                    String conventionRef,
                                                    String projet, Long autoriteContractanteId,
                                                    StatutCertificat statut, Instant from, Instant to,
                                                    int page, int size, AuthenticatedUser user) {
        List<CertificatCredit> scoped = resolveCertificatList(user, null);
        List<CertificatCreditDto> filtered = scoped.stream()
                .filter(c -> matchesText(nif, c.getEntreprise() != null ? c.getEntreprise().getNif() : null))
                .filter(c -> matchesEntreprise(entreprise, c))
                .filter(c -> matchesText(numeroMarche, marcheNumero(c)))
                .filter(c -> matchesText(conventionRef, conventionReference(c)))
                .filter(c -> matchesText(projet, conventionProjet(c)))
                .filter(c -> autoriteContractanteId == null
                        || autoriteContractanteId.equals(autoriteContractanteId(c)))
                .filter(c -> statut == null || c.getStatut() == statut)
                .filter(c -> withinPeriod(c.getDateEmission(), from, to))
                .map(this::toDto)
                .collect(Collectors.toList());
        return PageResponse.of(filtered, page, size);
    }

    /**
     * Critère « entreprise » : raison sociale <b>ou</b> NIF, insensible à la casse, en « contient ».
     *
     * <p>Chercher par NIF suppose de le connaître ; en pratique on cherche par nom. Les deux champs
     * sont donc interrogés par le même critère, plutôt que d'imposer à l'utilisateur de savoir
     * lequel il détient.
     */
    private boolean matchesEntreprise(String critere, CertificatCredit c) {
        if (critere == null || critere.isBlank()) {
            return true;
        }
        Entreprise e = c.getEntreprise();
        if (e == null) {
            // Crédit repris sans entreprise rattachée : il se retrouve par le NIF de son relevé.
            return matchesText(critere, c.getNifArchive());
        }
        return matchesText(critere, e.getRaisonSociale()) || matchesText(critere, e.getNif());
    }

    /**
     * Journal daté des crédits mis en place (statut OUVERT / MODIFIE / CLOTURE) sur une période, paginé,
     * avec agrégats financiers. Le filtre porte sur {@code dateMiseEnPlace} (fallback {@code dateEmission}).
     */
    @Transactional(readOnly = true)
    public CertificatCreditJournalDto journal(Instant from, Instant to, int page, int size, AuthenticatedUser user) {
        List<CertificatCredit> scoped = resolveCertificatList(user, null);
        List<CertificatCredit> misEnPlace = scoped.stream()
                .filter(c -> STATUTS_MIS_EN_PLACE.contains(c.getStatut()))
                .filter(c -> withinPeriod(journalDate(c), from, to))
                .sorted(Comparator.comparing(this::journalDate,
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .collect(Collectors.toList());

        BigDecimal totalCordon = BigDecimal.ZERO;
        BigDecimal totalTVA = BigDecimal.ZERO;
        BigDecimal totalSoldeCordon = BigDecimal.ZERO;
        BigDecimal totalSoldeTVA = BigDecimal.ZERO;
        for (CertificatCredit c : misEnPlace) {
            totalCordon = totalCordon.add(nz(c.getMontantCordon()));
            totalTVA = totalTVA.add(nz(c.getMontantTVAInterieure()));
            totalSoldeCordon = totalSoldeCordon.add(nz(c.getSoldeCordon()));
            totalSoldeTVA = totalSoldeTVA.add(nz(c.getSoldeTVA()));
        }

        List<CertificatCreditDto> dtos = misEnPlace.stream().map(this::toDto).collect(Collectors.toList());
        return CertificatCreditJournalDto.builder()
                .from(from)
                .to(to)
                .certificats(PageResponse.of(dtos, page, size))
                .nombreCredits(misEnPlace.size())
                .totalMontantCordon(totalCordon)
                .totalMontantTVAInterieure(totalTVA)
                .totalSoldeCordon(totalSoldeCordon)
                .totalSoldeTVA(totalSoldeTVA)
                .build();
    }

    /**
     * Fiche consolidée d'un crédit d'impôt par sa référence lisible (ex. CR-0001-01-2025). Une
     * référence saisie à l'ancien format (CR-001-01/2025) est encore reconnue.
     */
    @Transactional(readOnly = true)
    public CertificatCreditFicheDto getFicheByReference(String reference, AuthenticatedUser user) {
        CertificatCredit c = repository.findByReference(reference)
                .or(() -> repository.findByReference(FormatReference.convertirAncienFormat(reference)))
                // Référence du dépôt, remplacée à l'ouverture par le numéro du crédit (52/2026).
                .or(() -> repository.findFirstByReferenceDepotIgnoreCase(reference))
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND,
                        "Certificat de crédit non trouvé pour la référence: " + reference));
        if (user != null && !canAccessCertificat(c.getId(), user)) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé: certificat hors périmètre");
        }
        return buildFiche(c, user);
    }

    private CertificatCreditFicheDto buildFiche(CertificatCredit c, AuthenticatedUser user) {
        DemandeCorrection demande = c.getDemandeCorrection();
        mr.gov.finances.sgci.domain.entity.Convention convention = demande != null ? demande.getConvention() : null;
        mr.gov.finances.sgci.domain.entity.Marche marche = demande != null ? demande.getMarche() : null;
        mr.gov.finances.sgci.domain.entity.AutoriteContractante autorite = demande != null
                ? demande.getAutoriteContractante() : null;

        GroupementDto groupementDto = null;
        if (demande != null && demande.getGroupement() != null && demande.getGroupement().getId() != null) {
            groupementDto = groupementService.findById(demande.getGroupement().getId());
        }
        return CertificatCreditFicheDto.builder()
                .certificat(toDto(c))
                .entreprise(toEntrepriseFicheDto(c.getEntreprise()))
                .groupement(groupementDto)
                .convention(toConventionFicheDto(convention))
                .marche(toMarcheFicheDto(marche))
                .autoriteContractante(toAutoriteFicheDto(autorite))
                .intituleMarche(demande != null ? demande.getIntituleMarche() : null)
                .referenceAppelOffre(demande != null ? demande.getReferenceAppelOffre() : null)
                .documents(documentService.findByCertificatCreditId(c.getId(), user))
                .utilisations(utilisationCreditService.findByCertificatCreditId(c.getId(), user))
                .tvaStock(utilisationCreditService.findTvaStockByCertificat(c.getId()))
                .build();
    }

    private static BigDecimal nz(BigDecimal value) {
        return value != null ? value : BigDecimal.ZERO;
    }

    private static boolean matchesText(String criterion, String value) {
        if (criterion == null || criterion.isBlank()) {
            return true;
        }
        return value != null && value.toLowerCase().contains(criterion.toLowerCase());
    }

    private static boolean withinPeriod(Instant date, Instant from, Instant to) {
        if (from == null && to == null) {
            return true;
        }
        if (date == null) {
            return false;
        }
        if (from != null && date.isBefore(from)) {
            return false;
        }
        return to == null || !date.isAfter(to);
    }

    private Instant journalDate(CertificatCredit c) {
        return c.getDateMiseEnPlace() != null ? c.getDateMiseEnPlace() : c.getDateEmission();
    }

    private static String marcheNumero(CertificatCredit c) {
        return c.getDemandeCorrection() != null && c.getDemandeCorrection().getMarche() != null
                ? c.getDemandeCorrection().getMarche().getNumeroMarche() : null;
    }

    private static String conventionReference(CertificatCredit c) {
        return c.getDemandeCorrection() != null && c.getDemandeCorrection().getConvention() != null
                ? c.getDemandeCorrection().getConvention().getReference() : null;
    }

    private static String conventionProjet(CertificatCredit c) {
        return c.getDemandeCorrection() != null && c.getDemandeCorrection().getConvention() != null
                ? c.getDemandeCorrection().getConvention().getProjectReference() : null;
    }

    private static Long autoriteContractanteId(CertificatCredit c) {
        return c.getDemandeCorrection() != null && c.getDemandeCorrection().getAutoriteContractante() != null
                ? c.getDemandeCorrection().getAutoriteContractante().getId() : null;
    }

    private EntrepriseDto toEntrepriseFicheDto(Entreprise e) {
        if (e == null) {
            return null;
        }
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
                .build();
    }

    private ConventionDto toConventionFicheDto(mr.gov.finances.sgci.domain.entity.Convention convention) {
        if (convention == null) {
            return null;
        }
        return ConventionDto.builder()
                .id(convention.getId())
                .reference(convention.getReference())
                .projectReference(convention.getProjectReference())
                .intitule(convention.getIntitule())
                .bailleurId(convention.getBailleur() != null ? convention.getBailleur().getId() : null)
                .bailleurNom(convention.getBailleur() != null ? convention.getBailleur().getNom() : null)
                .dateSignature(convention.getDateSignature())
                .dateFin(convention.getDateFin())
                .montantDevise(convention.getMontantDevise())
                .montantMru(convention.getMontantMru())
                .deviseOrigine(convention.getDeviseOrigine())
                .tauxChange(convention.getTauxChange())
                .statut(convention.getStatut())
                .autoriteContractanteId(convention.getAutoriteContractante() != null ? convention.getAutoriteContractante().getId() : null)
                .autoriteContractanteNom(convention.getAutoriteContractante() != null ? convention.getAutoriteContractante().getNom() : null)
                .dateCreation(convention.getDateCreation())
                .build();
    }

    private MarcheDto toMarcheFicheDto(mr.gov.finances.sgci.domain.entity.Marche marche) {
        if (marche == null) {
            return null;
        }
        return MarcheDto.builder()
                .id(marche.getId())
                .conventionId(marche.getConvention() != null ? marche.getConvention().getId() : null)
                .demandeCorrectionId(marche.getDemandeCorrection() != null ? marche.getDemandeCorrection().getId() : null)
                .numeroMarche(marche.getNumeroMarche())
                .reference(marche.getReference())
                .intitule(marche.getIntitule())
                .dateSignature(marche.getDateSignature())
                .montantContratHt(marche.getMontantContratHt())
                .montantContratTtc(marche.getMontantContratTtc())
                .montantCreditImpot(marche.getMontantCreditImpot())
                .statut(marche.getStatut())
                .build();
    }

    private AutoriteContractanteDto toAutoriteFicheDto(mr.gov.finances.sgci.domain.entity.AutoriteContractante a) {
        if (a == null) {
            return null;
        }
        return AutoriteContractanteDto.builder()
                .id(a.getId())
                .nom(a.getNom())
                .code(a.getCode())
                .contact(a.getContact())
                .ministereTutelleNom(a.getMinistereTutelleNom())
                .ministereTutelleCode(a.getMinistereTutelleCode())
                .build();
    }

    /**
     * Les certificats de l'entreprise que l'appelant peut ouvrir : le périmètre de {@link #findById}.
     *
     * <p>Sans ce filtre, une entreprise lisait par identifiant les certificats d'une autre — montants
     * et soldes compris — et une autorité ceux nés des demandes des autres autorités. L'entreprise de
     * la route restreint le périmètre, elle ne l'élargit jamais.
     */
    @Transactional(readOnly = true)
    public List<CertificatCreditDto> findByEntreprise(Long entrepriseId, AuthenticatedUser user) {
        return repository.findByEntrepriseIdOrderByDateEmissionDescIdDesc(entrepriseId).stream()
                .filter(c -> canAccessCertificat(c.getId(), user))
                .map(this::toDto).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<CertificatCreditDto> findByStatut(StatutCertificat statut, AuthenticatedUser user) {
        List<CertificatCredit> list = resolveCertificatList(user, statut);
        return list.stream().map(this::toDto).collect(Collectors.toList());
    }

    private List<CertificatCredit> resolveCertificatList(AuthenticatedUser user, StatutCertificat statut) {
        if (user == null || user.getUserId() == null) {
            if (statut == null) {
                return repository.findAllByOrderByDateEmissionDescIdDesc();
            }
            return repository.findByStatutOrderByDateEmissionDescIdDesc(statut);
        }

        mr.gov.finances.sgci.domain.entity.Utilisateur u = utilisateurRepository.findById(user.getUserId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Utilisateur non trouvé"));
        Role role = user.getRole();

        List<CertificatCredit> base;
        if (role == Role.AUTORITE_CONTRACTANTE) {
            Long acId = effectiveIdentityService.resolveAutoriteContractanteId(user, u);
            if (acId == null) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Aucune autorité contractante liée à l'utilisateur");
            }
            base = repository.findAllByAutoriteContractanteId(acId);
        } else if (role == Role.AUTORITE_UPM || role == Role.AUTORITE_UEP) {
            base = repository.findAllByDelegueId(u.getId());
        } else if (role == Role.ENTREPRISE) {
            Long entId = effectiveIdentityService.resolveEntrepriseId(user, u);
            if (entId == null) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Aucune entreprise liée à l'utilisateur");
            }
            // Ses crédits de titulaire, puis ceux dont elle est sous-traitante autorisée : le compte
            // d'une entreprise sous-traitante est un compte « Entreprise » (recette, R19).
            base = new java.util.ArrayList<>(repository.findByEntrepriseIdOrderByDateEmissionDescIdDesc(entId));
            for (CertificatCredit c : sousTraitanceRepository.findCertificatsAutorisesPourSousTraitant(entId)) {
                if (base.stream().noneMatch(b -> b.getId().equals(c.getId()))) {
                    base.add(c);
                }
            }
        } else if (role == Role.SOUS_TRAITANT) {
            Long entId = effectiveIdentityService.resolveEntrepriseId(user, u);
            base = entId == null ? List.of() : sousTraitanceRepository.findCertificatsAutorisesPourSousTraitant(entId);
        } else {
            if (statut == null) {
                return repository.findAllByOrderByDateEmissionDescIdDesc();
            }
            return repository.findByStatutOrderByDateEmissionDescIdDesc(statut);
        }

        if (statut == null) {
            return base;
        }
        return base.stream().filter(c -> c.getStatut() == statut).collect(Collectors.toList());
    }

    /** Accessible aux services voisins : le périmètre d'un certificat est la même règle partout. */
    public boolean canAccessCertificat(Long certificatId, AuthenticatedUser user) {
        if (certificatId == null) {
            return false;
        }
        if (user == null || user.getUserId() == null) {
            return true;
        }
        mr.gov.finances.sgci.domain.entity.Utilisateur u = utilisateurRepository.findById(user.getUserId()).orElse(null);
        if (u == null || user.getRole() == null) {
            return false;
        }

        if (user.getRole() == Role.AUTORITE_CONTRACTANTE) {
            Long acId = effectiveIdentityService.resolveAutoriteContractanteId(user, u);
            if (acId == null) {
                return false;
            }
            return repository.findById(certificatId)
                    .map(c -> c.getDemandeCorrection() != null
                            && c.getDemandeCorrection().getAutoriteContractante() != null
                            && c.getDemandeCorrection().getAutoriteContractante().getId().equals(acId))
                    .orElse(false);
        }

        if (user.getRole() == Role.AUTORITE_UPM || user.getRole() == Role.AUTORITE_UEP) {
            return repository.existsAccessByDelegue(u.getId(), certificatId);
        }

        if (user.getRole() == Role.ENTREPRISE) {
            Long entId = effectiveIdentityService.resolveEntrepriseId(user, u);
            if (entId == null) {
                return false;
            }
            boolean titulaire = repository.findById(certificatId)
                    .map(c -> c.getEntreprise() != null
                            && c.getEntreprise().getId().equals(entId))
                    .orElse(false);
            return titulaire || sousTraitanceRepository.findByCertificatCreditIdAndSousTraitantEntrepriseIdAndStatut(
                    certificatId, entId, mr.gov.finances.sgci.domain.enums.StatutSousTraitance.AUTORISEE).isPresent();
        }

        if (user.getRole() == Role.SOUS_TRAITANT) {
            Long entId = effectiveIdentityService.resolveEntrepriseId(user, u);
            return entId != null && sousTraitanceRepository.findByCertificatCreditIdAndSousTraitantEntrepriseIdAndStatut(
                    certificatId, entId, mr.gov.finances.sgci.domain.enums.StatutSousTraitance.AUTORISEE).isPresent();
        }

        return true;
    }

    /**
     * Au plus un certificat non {@link StatutCertificat#ANNULE} par demande de correction.
     *
     * @param excludeCertificatId certificat courant à exclure (brouillon existant), ou {@code null} à la création
     */
    private void assertAtMostOneActiveCertificatPourDemande(Long demandeCorrectionId, Long excludeCertificatId) {
        if (demandeCorrectionId == null) {
            return;
        }
        long autres;
        if (excludeCertificatId == null) {
            autres = repository.countByDemandeCorrectionIdAndStatutNot(demandeCorrectionId, StatutCertificat.ANNULE);
        } else {
            autres = repository.countByDemandeCorrectionIdAndStatutNotAndIdNot(
                    demandeCorrectionId, StatutCertificat.ANNULE, excludeCertificatId);
        }
        if (autres > 0) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT,
                    "Un certificat de crédit actif existe déjà pour cette demande de correction");
        }
    }

    /** Mise à jour du contenu (PUT) : réservée aux déposants, pas aux acteurs de file. */
    private void assertDeposantPeutModifierDemandeMiseEnPlace(AuthenticatedUser user) {
        if (user == null || user.getRole() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Authentification requise");
        }
        Role r = user.getRole();
        if (r != Role.AUTORITE_CONTRACTANTE && r != Role.AUTORITE_UPM && r != Role.AUTORITE_UEP && r != Role.ENTREPRISE) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Modification réservée au déposant (autorité contractante, délégué ou entreprise)");
        }
    }

    @Transactional
    public CertificatCreditDto create(CreateCertificatCreditRequest request) {
        boolean brouillon = Boolean.TRUE.equals(request.getBrouillon());
        Entreprise entreprise = entrepriseRepository.findById(request.getEntrepriseId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Entreprise non trouvée"));

        // Le crédit se met en place depuis la demande de correction visée. La voie par la lettre de
        // correction (feuille d'évaluation) n'était alimentée par aucun écran ni aucun service : retirée.
        if (!brouillon && request.getDemandeCorrectionId() == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "La demande de correction est obligatoire pour la mise en place du crédit d'impôt");
        }

        DemandeCorrection demandeCorrection = null;
        if (request.getDemandeCorrectionId() != null) {
            demandeCorrection = demandeCorrectionRepository.findById(request.getDemandeCorrectionId())
                    .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Demande de correction non trouvée: " + request.getDemandeCorrectionId()));
        }

        if (!brouillon) {
            assertMiseEnPlaceTrigger(demandeCorrection);
        }

        if (demandeCorrection != null && demandeCorrection.getId() != null) {
            assertAtMostOneActiveCertificatPourDemande(demandeCorrection.getId(), null);
        }

        if (!brouillon && demandeCorrection != null && demandeCorrection.getEntreprise() != null
                && demandeCorrection.getEntreprise().getId() != null
                && !demandeCorrection.getEntreprise().getId().equals(entreprise.getId())) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Incohérence: l'entreprise de la demande de correction ne correspond pas à l'entreprise du certificat");
        }

        String numero = "CERT-" + Instant.now().getEpochSecond() + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        // soldeCordon = droits hors TVA seulement (b), pas b+d : la TVA est suivie séparément dans tvaImportationDouane
        BigDecimal defaultSolde = request.getDroitsEtTaxesDouaneHorsTva() != null
                ? request.getDroitsEtTaxesDouaneHorsTva()
                : request.getMontantCordon();
        BigDecimal soldeCordon = request.getSoldeCordon() != null ? request.getSoldeCordon() : defaultSolde;
        BigDecimal soldeTVA = request.getSoldeTVA() != null ? request.getSoldeTVA() : request.getMontantTVAInterieure();
        // Même règle que la demande de correction : sans ses pièces obligatoires, la mise en place
        // reste en brouillon, et la soumission les vérifie (anomalies A31 et A42).
        if (!brouillon && requirementValidator.exigeDesPiecesAuDepot(ProcessusDocument.MISE_EN_PLACE_CI)) {
            brouillon = true;
        }
        StatutCertificat initialStatut = brouillon ? StatutCertificat.BROUILLON : StatutCertificat.ENVOYEE;
        CertificatCredit entity = CertificatCredit.builder()
                .numero(numero)
                .reference(referenceSequenceGenerator.next(ReferenceSequenceGenerator.PREFIX_CERTIFICAT))
                .dateEmission(Instant.now())
                .dateValidite(request.getDateValidite())
                .montantCordon(request.getMontantCordon())
                .montantTVAInterieure(request.getMontantTVAInterieure())
                .soldeCordon(soldeCordon)
                .soldeTVA(soldeTVA)
                .statut(initialStatut)
                // Déposé maintenant : le circuit « Trésor » s'applique. Un brouillon le recevra à sa soumission.
                .circuitTresor(brouillon ? null : circuitTresorActivation.marqueurDepot())
                .entreprise(entreprise)
                .demandeCorrection(demandeCorrection)
                .build();
        applyRecapFromCreateRequest(entity, request);
        assertRecapitulatifCoherence(entity);
        entity = repository.save(entity);

        CertificatCreditDto result = toDto(entity);
        auditService.log(AuditAction.CREATE, "CertificatCredit", String.valueOf(entity.getId()), result);
        // Circuit « Trésor » : les membres sont informés du dépôt (l'ancien circuit ne notifie qu'à
        // la prise en charge, faite par les directions qui visent).
        if (entity.circuitTresor()) {
            notifyCertificat(entity, StatutCertificat.ENVOYEE);
        }
        return result;
    }

    /**
     * Prise en charge par un acteur DGI / DGD / DGTCP : {@link StatutCertificat#ENVOYEE} → {@link StatutCertificat#EN_CONTROLE}.
     * Délègue à {@link #updateStatut(Long, StatutCertificat, AuthenticatedUser)} (rattachement GED, notifications).
     */
    @Transactional
    public CertificatCreditDto prendreEnCharge(Long id, AuthenticatedUser user) {
        CertificatCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + id));
        if (entity.getStatut() != StatutCertificat.ENVOYEE) {
            throw ApiException.conflict(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Prise en charge réservée aux certificats en statut ENVOYEE (statut actuel: " + entity.getStatut() + ")");
        }
        return updateStatut(id, StatutCertificat.EN_CONTROLE, user);
    }

    @Transactional
    public CertificatCreditDto soumettreBrouillon(Long id, AuthenticatedUser user) {
        CertificatCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + id));
        if (user == null || user.getUserId() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Authentification requise");
        }
        if (!canAccessCertificat(id, user)) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé");
        }
        if (entity.getStatut() != StatutCertificat.BROUILLON) {
            throw ApiException.conflict(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Soumission réservée aux certificats en brouillon (statut: " + entity.getStatut() + ")");
        }
        if (entity.getDemandeCorrection() != null && entity.getDemandeCorrection().getId() != null) {
            assertAtMostOneActiveCertificatPourDemande(entity.getDemandeCorrection().getId(), entity.getId());
        }
        assertMiseEnPlaceTrigger(entity.getDemandeCorrection());
        requirementValidator.assertPiecesDepotPresentes(ProcessusDocument.MISE_EN_PLACE_CI,
                documentService.findActiveDocumentTypes(entity.getId()));
        workflow.validateTransition(StatutCertificat.BROUILLON, StatutCertificat.ENVOYEE);
        entity.setStatut(StatutCertificat.ENVOYEE);
        // Tout dépôt suit désormais le circuit « Trésor » ; seuls les dossiers déjà déposés gardent l'ancien.
        entity.setCircuitTresor(circuitTresorActivation.marqueurDepot());
        // Déposé maintenant : la date du brouillon n'est pas celle du dépôt (récépissé, reporting).
        entity.setDateEmission(java.time.Instant.now());
        entity = repository.save(entity);
        CertificatCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "CertificatCredit", String.valueOf(id), result);
        notifyCertificat(entity, StatutCertificat.ENVOYEE);
        return result;
    }

    @Transactional
    public CertificatCreditDto updateBrouillon(Long id, CreateCertificatCreditRequest request, AuthenticatedUser user) {
        CertificatCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + id));
        if (user == null || user.getUserId() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Authentification requise");
        }
        if (!canAccessCertificat(id, user)) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé");
        }
        assertDeposantPeutModifierDemandeMiseEnPlace(user);
        // Volontairement non délégué à ModificationDossierPolicy, qui serait plus permissive : elle
        // autorise les montants pendant l'instruction, parce que c'est le stade où la DGTCP
        // renseigne le récapitulatif. Ici l'écrivain est le déposant, et pour lui le dossier se
        // ferme à la prise en charge. Même objet, même stade, deux acteurs, deux régimes — la
        // politique arbitre le stade, pas l'acteur.
        if (entity.getStatut() != StatutCertificat.BROUILLON && entity.getStatut() != StatutCertificat.ENVOYEE) {
            throw ApiException.conflict(ApiErrorCode.DEMANDE_NON_EDITABLE,
                    "Modification réservée aux statuts BROUILLON et ENVOYEE (avant prise en charge par les services)");
        }

        Entreprise entreprise = entrepriseRepository.findById(request.getEntrepriseId())
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Entreprise non trouvée"));

        DemandeCorrection demandeCorrection = null;
        if (request.getDemandeCorrectionId() != null) {
            demandeCorrection = demandeCorrectionRepository.findById(request.getDemandeCorrectionId())
                    .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Demande de correction non trouvée"));
        }

        if (demandeCorrection != null && demandeCorrection.getId() != null) {
            assertAtMostOneActiveCertificatPourDemande(demandeCorrection.getId(), id);
        }

        entity.setEntreprise(entreprise);
        entity.setDemandeCorrection(demandeCorrection);
        entity.setDateValidite(request.getDateValidite());
        entity.setMontantCordon(request.getMontantCordon());
        entity.setMontantTVAInterieure(request.getMontantTVAInterieure());
        BigDecimal defaultSoldeUpd = request.getDroitsEtTaxesDouaneHorsTva() != null
                ? request.getDroitsEtTaxesDouaneHorsTva()
                : request.getMontantCordon();
        BigDecimal soldeCordon = request.getSoldeCordon() != null ? request.getSoldeCordon() : defaultSoldeUpd;
        BigDecimal soldeTVA = request.getSoldeTVA() != null ? request.getSoldeTVA() : request.getMontantTVAInterieure();
        entity.setSoldeCordon(soldeCordon);
        entity.setSoldeTVA(soldeTVA);
        applyRecapFromCreateRequest(entity, request);
        assertRecapitulatifCoherence(entity);
        entity = repository.save(entity);
        CertificatCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "CertificatCredit", String.valueOf(id), result);
        return result;
    }

    /**
     * Correction administrateur (ADMIN_SI) d'informations d'un certificat de crédit, à tout moment
     * quel que soit le statut (y compris après ouverture). Patch partiel, motif obligatoire,
     * journalisée dans l'audit sous {@link AuditAction#ADMIN_CORRECTION}.
     * <p>
     * Sécurité financière : la correction de montantCordon/montantTVAInterieure est refusée dès
     * qu'une demande d'utilisation existe déjà sur ce certificat, pour ne jamais désynchroniser un
     * solde déjà engagé. Les autres champs (récapitulatif, date de validité) restent corrigeables
     * sans cette contrainte.
     */
    @Transactional
    public CertificatCreditDto adminCorrectInfo(Long id, AdminCorrectionCertificatRequest request, String motif, AuthenticatedUser user) {
        assertAdminOverride(user, motif);
        CertificatCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + id));

        // L'override applique volontairement un régime différent de ModificationDossierPolicy : son
        // critère n'est pas le stade mais l'engagement. Corriger une erreur de saisie sur un crédit
        // ouvert mais non encore consommé est précisément ce à quoi il sert ; le lui interdire au
        // motif du statut le rendrait inutile. En revanche un solde déjà entamé reste intouchable.
        boolean utilisationsExistent = !utilisationCreditRepository.findByCertificatCreditId(id).isEmpty();

        boolean touchesMontants = request.getMontantCordon() != null || request.getMontantTVAInterieure() != null;
        if (touchesMontants && utilisationsExistent) {
            throw ApiException.conflict(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Correction du montant cordon / TVA intérieure impossible : des demandes d'utilisation existent déjà sur ce certificat (risque de désynchronisation des soldes)");
        }

        // tvaImportationDouane échappait à cette garde parce que le javadoc le rangeait dans « le
        // récapitulatif ». C'est pourtant le quota TVA restant, décrémenté par chaque liquidation :
        // le réécrire sur un crédit consommé rend du quota qui a déjà été dépensé.
        if (request.getTvaImportationDouane() != null && utilisationsExistent) {
            throw ApiException.conflict(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Correction du quota de TVA à l'importation impossible : des demandes "
                            + "d'utilisation l'ont déjà entamé sur ce certificat");
        }

        if (request.getDateValidite() != null) {
            entity.setDateValidite(request.getDateValidite());
        }
        if (request.getMontantCordon() != null) {
            entity.setMontantCordon(request.getMontantCordon());
        }
        if (request.getMontantTVAInterieure() != null) {
            entity.setMontantTVAInterieure(request.getMontantTVAInterieure());
        }
        if (request.getValeurDouaneFournitures() != null) {
            entity.setValeurDouaneFournitures(request.getValeurDouaneFournitures());
        }
        if (request.getDroitsEtTaxesDouaneHorsTva() != null) {
            entity.setDroitsEtTaxesDouaneHorsTva(request.getDroitsEtTaxesDouaneHorsTva());
        }
        if (request.getTaxesConsommation() != null) {
            entity.setTaxesConsommation(request.getTaxesConsommation());
        }
        if (request.getTvaImportationDouane() != null) {
            // Sans utilisation (garde ci-dessus), le quota restant et l'accord ne font qu'un. Le
            // récapitulatif et les états lisent l'accord : n'écrire que le restant laissait (d)
            // inchangé partout ailleurs, et l'égalité du cordon se vérifiait avec l'ancienne valeur.
            entity.setTvaImportationDouaneAccordee(request.getTvaImportationDouane());
            entity.setTvaImportationDouane(request.getTvaImportationDouane());
        }
        if (request.getMontantMarcheHt() != null) {
            entity.setMontantMarcheHt(request.getMontantMarcheHt());
        }
        if (request.getTvaCollecteeTravaux() != null) {
            entity.setTvaCollecteeTravaux(request.getTvaCollecteeTravaux());
        }

        // Ce chemin était le seul à écrire le récapitulatif sans vérifier sa cohérence : create,
        // updateBrouillon et applyMontants l'exigent tous. Un certificat pouvait donc en sortir
        // dans un état que sa propre création aurait refusé.
        //
        // La vérification ne porte que sur les corrections qui touchent le récapitulatif. Un
        // override sert aussi à réparer un dossier déjà incohérent — typiquement repris d'archive —
        // et rendre le contrôle inconditionnel empêcherait de corriger son intitulé ou sa date de
        // validité tant que ses montants n'auraient pas été redressés.
        if (toucheLeRecapitulatif(request)) {
            assertRecapitulatifCoherence(entity);
        }

        entity = repository.save(entity);
        CertificatCreditDto result = toDto(entity);
        auditService.log(AuditAction.ADMIN_CORRECTION, "CertificatCredit", String.valueOf(id), result, motif);
        return result;
    }

    /**
     * La correction touche-t-elle l'une des lignes liées par les deux égalités du récapitulatif ?
     * (g) en fait partie (TVA intérieure = g − d) : sans lui, le corriger seul passait sans contrôle.
     * L'écran de correction reprend cette liste pour vérifier les égalités avant l'envoi.
     */
    private static boolean toucheLeRecapitulatif(AdminCorrectionCertificatRequest request) {
        return request.getMontantCordon() != null
                || request.getMontantTVAInterieure() != null
                || request.getValeurDouaneFournitures() != null
                || request.getDroitsEtTaxesDouaneHorsTva() != null
                || request.getTaxesConsommation() != null
                || request.getTvaImportationDouane() != null
                || request.getTvaCollecteeTravaux() != null;
    }

    /** Au moins une utilisation s'adosse-t-elle à ce certificat ? */
    private boolean aDesUtilisations(CertificatCredit entity) {
        return entity != null && entity.getId() != null
                && !utilisationCreditRepository.findByCertificatCreditId(entity.getId()).isEmpty();
    }

    /**
     * Prise en charge du certificat par l'administrateur, à la place de la DGI, de la DGD ou de la
     * DGTCP ({@code ENVOYEE → EN_CONTROLE}).
     *
     * <p>Premier maillon permettant à l'administrateur de mener la mise en place de bout en bout,
     * sans rendre la main aux directions.
     */
    @Transactional
    public CertificatCreditDto adminPrendreEnCharge(Long id, String motif, AuthenticatedUser user) {
        assertAdminOverride(user, motif);
        CertificatCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + id));

        StatutCertificat actuel = entity.getStatut();
        if (actuel == StatutCertificat.EN_CONTROLE) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT, "Le certificat est déjà en contrôle");
        }
        if (actuel != StatutCertificat.ENVOYEE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "La prise en charge suppose un certificat au statut ENVOYEE. Statut actuel: " + actuel);
        }

        workflow.validateTransition(actuel, StatutCertificat.EN_CONTROLE);
        entity.setStatut(StatutCertificat.EN_CONTROLE);
        entity = repository.save(entity);

        // Même rattachement GED que la prise en charge ordinaire (voir updateStatut).
        if (entity.getDemandeCorrection() != null && entity.getDemandeCorrection().getId() != null) {
            dossierGedService.attachCertificatToDossier(entity.getDemandeCorrection().getId(), entity.getId());
        }

        CertificatCreditDto result = toDto(entity);
        auditService.log(AuditAction.ADMIN_CORRECTION, "CertificatCredit", String.valueOf(id), result, motif);
        workflowNotificationHelper.certificatStatut(entity, StatutCertificat.EN_CONTROLE.name(), user, null);
        return result;
    }

    /**
     * Saisie des montants du récapitulatif par l'administrateur, à la place de la DGTCP.
     *
     * <p>Les montants conditionnent le visa DGTCP : sans cette action, l'administrateur devrait
     * réclamer leur saisie à la direction avant de pouvoir viser à sa place. Le traitement est
     * strictement celui de {@link #updateMontants}, soldes provisoires compris.
     */
    @Transactional
    public CertificatCreditDto adminRenseignerMontants(Long id,
                                                      UpdateCertificatCreditMontantsRequest request,
                                                      String motif,
                                                      AuthenticatedUser user) {
        assertAdminOverride(user, motif);
        CertificatCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + id));

        // Après ouverture, les montants alimentent des soldes déjà consommés : passer par la
        // correction administrateur, qui refuse l'opération si des utilisations existent.
        if (entity.getStatut() == StatutCertificat.OUVERT
                || entity.getStatut() == StatutCertificat.MODIFIE
                || entity.getStatut() == StatutCertificat.CLOTURE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Le crédit est déjà ouvert : utilisez la correction administrateur pour ajuster les montants. Statut actuel: "
                            + entity.getStatut());
        }

        applyMontants(entity, request);
        entity = repository.save(entity);

        CertificatCreditDto result = toDto(entity);
        auditService.log(AuditAction.ADMIN_CORRECTION, "CertificatCredit", String.valueOf(id), result, motif);
        return result;
    }

    /**
     * Validation présidentielle prononcée par l'administrateur à la place du Président.
     *
     * <p>Pendant exact de {@code DemandeCorrectionService.adminAdopterPourPresident}. S'arrête
     * volontairement à {@code VALIDE_PRESIDENT} : l'ouverture du crédit, qui initialise les soldes,
     * relève de {@link #adminOuvrirCredit}, sous une permission distincte.
     *
     * <p>Le certificat signé doit être présent — s'y substituer sans produire la pièce ne ferait
     * que fabriquer un statut vide.
     */
    @Transactional
    public CertificatCreditDto adminValiderPourPresident(Long id, String motif, AuthenticatedUser user) {
        assertAdminOverride(user, motif);
        CertificatCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + id));

        StatutCertificat actuel = entity.getStatut();
        if (actuel == StatutCertificat.VALIDE_PRESIDENT || actuel == StatutCertificat.EN_OUVERTURE_DGTCP
                || actuel == StatutCertificat.OUVERT || actuel == StatutCertificat.MODIFIE
                || actuel == StatutCertificat.CLOTURE) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT,
                    "Validation impossible: le certificat est déjà validé. Statut actuel: " + actuel);
        }
        if (actuel != StatutCertificat.EN_VALIDATION_PRESIDENT) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Le certificat doit être en statut EN_VALIDATION_PRESIDENT : les visas requis "
                            + visaRequirementResolver.requiredRolesForCertificat(entity)
                            + " doivent être posés au préalable. Statut actuel: " + actuel);
        }

        documentService.assertActiveDocumentPresent(id,
                mr.gov.finances.sgci.domain.enums.TypeDocument.CERTIFICAT_CREDIT_IMPOTS.name(),
                "avant validation Président (à téléverser avec le visa administrateur)");

        workflow.validateTransition(actuel, StatutCertificat.VALIDE_PRESIDENT);
        entity.setStatut(StatutCertificat.VALIDE_PRESIDENT);
        entity = repository.save(entity);

        CertificatCreditDto result = toDto(entity);
        auditService.log(AuditAction.ADMIN_CORRECTION, "CertificatCredit", String.valueOf(id), result, motif);
        // actor renseigné (contrairement à notifyCertificat) pour tracer l'administrateur substitué.
        workflowNotificationHelper.certificatStatut(entity, StatutCertificat.VALIDE_PRESIDENT.name(), user, null);
        return result;
    }

    /**
     * Ouverture du crédit prononcée par l'administrateur à la place du Président ou de la DGTCP.
     *
     * <p>Action délibérément distincte de {@link #adminValiderPourPresident} : elle produit un effet
     * financier — initialisation des soldes — et exige donc que la validation présidentielle ait déjà
     * eu lieu. Le statut {@code EN_VALIDATION_PRESIDENT} n'est pas accepté ici.
     */
    @Transactional
    public CertificatCreditDto adminOuvrirCredit(Long id, String motif, AuthenticatedUser user) {
        assertAdminOverride(user, motif);
        CertificatCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + id));

        StatutCertificat actuel = entity.getStatut();
        if (actuel == StatutCertificat.OUVERT) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT, "Le crédit est déjà ouvert");
        }
        if (actuel != StatutCertificat.VALIDE_PRESIDENT && actuel != StatutCertificat.EN_OUVERTURE_DGTCP) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "L'ouverture administrateur suppose la validation présidentielle acquise : statut attendu "
                            + StatutCertificat.VALIDE_PRESIDENT + " ou " + StatutCertificat.EN_OUVERTURE_DGTCP
                            + ". Statut actuel: " + actuel);
        }

        workflow.validateTransition(actuel, StatutCertificat.OUVERT);
        applyOuvertureInitialisation(entity);
        entity.setStatut(StatutCertificat.OUVERT);
        entity = repository.save(entity);

        CertificatCreditDto result = toDto(entity);
        auditService.log(AuditAction.ADMIN_CORRECTION, "CertificatCredit", String.valueOf(id), result, motif);
        workflowNotificationHelper.certificatStatut(entity, StatutCertificat.OUVERT.name(), user, null);
        return result;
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
     * Suppression définitive d'un brouillon uniquement. Les certificats déjà en circuit se gèrent par annulation (statut ANNULE).
     */
    @Transactional
    public void deleteBrouillon(Long id, AuthenticatedUser user) {
        CertificatCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + id));
        if (user == null || user.getUserId() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Authentification requise");
        }
        if (!canAccessCertificat(id, user)) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé");
        }
        if (entity.getStatut() != StatutCertificat.BROUILLON) {
            throw ApiException.conflict(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Suppression réservée aux brouillons. Pour un certificat déjà soumis, utilisez l'annulation (statut ANNULE).");
        }
        for (UtilisationCredit u : utilisationCreditRepository.findByCertificatCreditId(id)) {
            if (u.getStatut() != StatutUtilisation.BROUILLON) {
                throw ApiException.conflict(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                        "Suppression impossible : une utilisation liée n'est pas en brouillon (statut: " + u.getStatut() + ")");
            }
            utilisationCreditService.deleteBrouillon(u.getId(), user);
        }
        decisionCertificatCreditRepository.findByCertificatCreditId(id).forEach(decisionCertificatCreditRepository::delete);
        documentCertificatCreditRepository.findByCertificatCreditId(id).forEach(documentCertificatCreditRepository::delete);
        tvaDeductibleStockRepository.findByCertificatCreditIdOrderByDateCreationAsc(id).forEach(tvaDeductibleStockRepository::delete);
        dossierGedService.clearCertificatFromDossierIfPresent(id);
        auditService.log(AuditAction.DELETE, "CertificatCredit", String.valueOf(id), null);
        repository.delete(entity);
    }

    /**
     * Circuit « Trésor » : la DGTCP ouvre le crédit, dépose le certificat qu'elle a généré et le
     * transmet au Président pour signature.
     *
     * <p>« Ouvrir » arrête les montants et pose les soldes ; le crédit ne devient utilisable qu'à la
     * signature du Président ({@code OUVERT}), qui pose aussi la date de mise en place. Le certificat
     * déposé ici est la version à signer : pièce interne, jamais montrée à l'entreprise.
     *
     * <p>Statut résultant : {@link StatutCertificat#EN_VALIDATION_PRESIDENT}.
     */
    @Transactional(rollbackFor = Exception.class)
    public CertificatCreditDto ouvrirEtTransmettre(Long id, org.springframework.web.multipart.MultipartFile certificatASigner,
                                                   AuthenticatedUser user) throws java.io.IOException {
        if (user == null || user.getRole() != Role.DGTCP) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Seule la DGTCP ouvre le crédit et transmet le certificat au Président");
        }
        CertificatCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + id));
        if (entity.getStatut() == StatutCertificat.EN_VALIDATION_PRESIDENT && entity.circuitTresor()) {
            // Idempotence : un double clic ne doit pas produire un 409.
            return toDto(entity);
        }
        entity = transmettreAuPresident(entity, certificatASigner, user);

        CertificatCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "CertificatCredit", String.valueOf(id),
                java.util.Map.of("evenement", "Crédit ouvert par le Trésor, certificat transmis au Président",
                        "statut", StatutCertificat.EN_VALIDATION_PRESIDENT.name()));
        workflowNotificationHelper.certificatStatut(entity, StatutCertificat.EN_VALIDATION_PRESIDENT.name(), user, null);
        return result;
    }

    /**
     * Circuit « Trésor » : l'administrateur ouvre le crédit et transmet le certificat au Président à
     * la place de la DGTCP (absence, compte bloqué). Mêmes contrôles que {@link #ouvrirEtTransmettre}
     * (montants renseignés, aucune demande de pièce ouverte) ; motif obligatoire, tracé au journal
     * d'audit comme les autres gestes de l'administrateur.
     */
    @Transactional(rollbackFor = Exception.class)
    public CertificatCreditDto adminOuvrirEtTransmettre(Long id, org.springframework.web.multipart.MultipartFile certificatASigner,
                                                        String motif, AuthenticatedUser user) throws java.io.IOException {
        assertAdminOverride(user, motif);
        CertificatCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + id));
        if (entity.getStatut() == StatutCertificat.EN_VALIDATION_PRESIDENT && entity.circuitTresor()) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT, "Le certificat est déjà transmis au Président");
        }
        entity = transmettreAuPresident(entity, certificatASigner, user);

        CertificatCreditDto result = toDto(entity);
        auditService.log(AuditAction.ADMIN_CORRECTION, "CertificatCredit", String.valueOf(id), result, motif);
        workflowNotificationHelper.certificatStatut(entity, StatutCertificat.EN_VALIDATION_PRESIDENT.name(), user, null);
        return result;
    }

    /**
     * Circuit « Trésor » : numéro du crédit demandé par l'écran juste avant de générer le certificat à
     * signer, pour qu'il y soit imprimé ({@code 52/2026}). Mêmes conditions que l'ouverture (dossier pris en
     * charge, montants renseignés, aucune demande de pièce ouverte). Idempotent : un dossier déjà numéroté
     * garde son numéro.
     */
    @Transactional
    public CertificatCreditDto attribuerNumero(Long id, AuthenticatedUser user) {
        if (user == null || (user.getRole() != Role.DGTCP && user.getRole() != Role.ADMIN_SI)) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Le numéro du crédit est attribué par la DGTCP à l'ouverture du crédit");
        }
        CertificatCredit entity = repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + id));
        if (NumerotationDossiersService.estNumeroCredit(entity.getReference())) {
            return toDto(entity);
        }
        if (!entity.circuitTresor()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Ce dossier suit l'ancien circuit : son numéro est attribué à l'ouverture du crédit");
        }
        if (entity.getStatut() != StatutCertificat.EN_CONTROLE && entity.getStatut() != StatutCertificat.A_RECONTROLER) {
            throw ApiException.conflict(ApiErrorCode.STATUT_INCOMPATIBLE,
                    "Le dossier doit être pris en charge par la DGTCP (en contrôle). Statut actuel : " + entity.getStatut());
        }
        boolean rejetOuvert = !decisionCertificatCreditRepository.findByCertificatCreditIdAndDecisionAndRejetTempStatus(
                id, mr.gov.finances.sgci.domain.enums.DecisionCorrectionType.REJET_TEMP,
                mr.gov.finances.sgci.domain.enums.RejetTempStatus.OUVERT).isEmpty();
        if (rejetOuvert) {
            throw ApiException.conflict(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Une demande de pièce est encore ouverte : le crédit ne peut pas être ouvert avant sa résolution");
        }
        assertMontantsRenseignes(entity);
        String depot = entity.getReference();
        numerotation.numeroterCredit(entity);
        auditService.log(AuditAction.UPDATE, "CertificatCredit", String.valueOf(id),
                java.util.Map.of("evenement", "Numéro du crédit attribué à l'ouverture",
                        "referenceDepot", depot == null ? "" : depot, "numero", entity.getReference()));
        return toDto(entity);
    }

    /** Contrôles et transition communs à la transmission par la DGTCP et par l'administrateur. */
    private CertificatCredit transmettreAuPresident(CertificatCredit entity,
                                                    org.springframework.web.multipart.MultipartFile certificatASigner,
                                                    AuthenticatedUser user) throws java.io.IOException {
        Long id = entity.getId();
        if (!entity.circuitTresor()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Ce dossier a été déposé avant le circuit Trésor : il suit l'ancien circuit (visas DGI, DGD et DGTCP)");
        }
        if (entity.getStatut() != StatutCertificat.EN_CONTROLE && entity.getStatut() != StatutCertificat.A_RECONTROLER) {
            throw ApiException.conflict(ApiErrorCode.STATUT_INCOMPATIBLE,
                    "Le dossier doit être pris en charge par la DGTCP (en contrôle). Statut actuel : " + entity.getStatut());
        }
        boolean rejetOuvert = !decisionCertificatCreditRepository.findByCertificatCreditIdAndDecisionAndRejetTempStatus(
                id, mr.gov.finances.sgci.domain.enums.DecisionCorrectionType.REJET_TEMP,
                mr.gov.finances.sgci.domain.enums.RejetTempStatus.OUVERT).isEmpty();
        if (rejetOuvert) {
            throw ApiException.conflict(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Une demande de pièce est encore ouverte : le crédit ne peut pas être ouvert avant sa résolution");
        }
        assertMontantsRenseignes(entity);
        if (certificatASigner == null || certificatASigner.isEmpty()) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Le certificat généré par le Trésor est obligatoire à la transmission");
        }

        documentService.upload(id, "CERTIFICAT_CREDIT_A_SIGNER", null, certificatASigner, user);

        // Le Trésor ouvre le crédit : il reçoit son numéro (s'il ne l'a pas demandé avant de générer le certificat).
        numerotation.numeroterCredit(entity);
        workflow.validateTransition(entity.getStatut(), StatutCertificat.EN_VALIDATION_PRESIDENT);
        entity.setStatut(StatutCertificat.EN_VALIDATION_PRESIDENT);
        return repository.save(entity);
    }

    @Transactional
    public CertificatCreditDto updateStatut(Long id, StatutCertificat statut, AuthenticatedUser user) {
        CertificatCredit entity = repository.findById(id).orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + id));
        if (user == null || user.getUserId() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Authentification requise");
        }
        if (!canAccessCertificat(id, user)) {
            throw ApiException.forbidden(ApiErrorCode.ACCESS_DENIED, "Accès refusé: certificat hors périmètre");
        }
        StatutCertificat fromStatut = entity.getStatut();
        if (fromStatut == StatutCertificat.BROUILLON
                && (statut == StatutCertificat.ENVOYEE || statut == StatutCertificat.EN_CONTROLE)) {
            return soumettreBrouillon(id, user);
        }
        workflow.validateTransition(entity.getStatut(), statut);

        assertActorCanTransition(entity, statut, user);

        // Le certificat signé est exigé du titulaire comme de son suppléant. Sans ce contrôle, le
        // Président pouvait valider sans avoir déposé la pièce, alors que l'ADMIN_SI substitué en
        // était empêché (adminValiderPourPresident) : le suppléant était tenu plus strictement que
        // le titulaire, exactement l'inverse de ce qu'on attend.
        if (statut == StatutCertificat.VALIDE_PRESIDENT && fromStatut != StatutCertificat.VALIDE_PRESIDENT) {
            documentService.assertActiveDocumentPresent(id,
                    mr.gov.finances.sgci.domain.enums.TypeDocument.CERTIFICAT_CREDIT_IMPOTS.name(),
                    "avant validation Président");
        }

        if (statut == StatutCertificat.OUVERT && fromStatut != StatutCertificat.OUVERT) {
            applyOuvertureInitialisation(entity);
        }

        entity.setStatut(statut);
        entity = repository.save(entity);

        if (fromStatut == StatutCertificat.ENVOYEE && statut == StatutCertificat.EN_CONTROLE
                && entity.getDemandeCorrection() != null && entity.getDemandeCorrection().getId() != null) {
            dossierGedService.attachCertificatToDossier(entity.getDemandeCorrection().getId(), entity.getId());
        }
        CertificatCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "CertificatCredit", String.valueOf(id), result);
        notifyCertificat(entity, statut);
        return result;
    }

    /**
     * Initialisation appliquée à l'ouverture du crédit : date de mise en place et les trois soldes.
     *
     * <p>Ces soldes sont la source de vérité des {@code UtilisationCredit} : ce bloc ne doit jamais
     * être dupliqué. Appelé par {@link #updateStatut} et par {@link #adminOuvrirCredit}.
     */
    private void applyOuvertureInitialisation(CertificatCredit entity) {
        assertMontantsRenseignes(entity);
        // Dossiers de l'ancien circuit : le numéro arrive à l'ouverture (le circuit Trésor l'a reçu à la transmission).
        numerotation.numeroterCredit(entity);
        if (entity.getDateMiseEnPlace() == null) {
            entity.setDateMiseEnPlace(Instant.now());
        }
        // soldeCordon = droits hors TVA (b) seulement — la TVA est suivie séparément
        BigDecimal droits = entity.getDroitsEtTaxesDouaneHorsTva() != null
                ? entity.getDroitsEtTaxesDouaneHorsTva().add(nz(entity.getTaxesConsommation()))
                : (entity.getMontantCordon() != null ? entity.getMontantCordon() : BigDecimal.ZERO);
        BigDecimal montantTVA = entity.getMontantTVAInterieure() != null ? entity.getMontantTVAInterieure() : BigDecimal.ZERO;
        BigDecimal tvaAccordee = entity.getTvaImportationDouaneAccordee() != null
                ? entity.getTvaImportationDouaneAccordee() : BigDecimal.ZERO;

        if (entity.getSoldeCordon() == null) {
            entity.setSoldeCordon(droits);
        }
        if (entity.getSoldeTVA() == null) {
            entity.setSoldeTVA(montantTVA);
        }
        // Initialiser tvaImportationDouane si absent ou nul — c'est le quota TVA cordon disponible (d)
        if (entity.getTvaImportationDouane() == null
                || entity.getTvaImportationDouane().compareTo(BigDecimal.ZERO) == 0) {
            entity.setTvaImportationDouane(tvaAccordee);
        }
    }

    @Transactional
    public CertificatCreditDto updateMontants(Long id, UpdateCertificatCreditMontantsRequest request, AuthenticatedUser user) {
        if (user == null || user.getRole() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        if (user.getRole() != Role.DGTCP) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Seul DGTCP peut renseigner les montants");
        }
        CertificatCredit entity = repository.findById(id).orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + id));
        if (entity.circuitTresor() && entity.getStatut() == StatutCertificat.EN_VALIDATION_PRESIDENT) {
            throw ApiException.conflict(ApiErrorCode.DEMANDE_NON_EDITABLE,
                    "Les montants sont arrêtés : le crédit a été ouvert et le certificat transmis au Président");
        }
        applyMontants(entity, request);
        entity = repository.save(entity);
        CertificatCreditDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "CertificatCredit", String.valueOf(id), result);
        return result;
    }

    /**
     * Écriture des montants du récapitulatif et synchronisation des soldes provisoires.
     *
     * <p>Partagée entre la saisie DGTCP ({@link #updateMontants}) et la saisie administrateur
     * ({@link #adminRenseignerMontants}) : les deux doivent produire exactement le même état,
     * faute de quoi un certificat instruit par l'administrateur afficherait des soldes différents.
     */
    private void applyMontants(CertificatCredit entity, UpdateCertificatCreditMontantsRequest request) {

        boolean utilisationsExistent = aDesUtilisations(entity);

        // Le stade commande : les montants de référence se figent dès l'ouverture du crédit, et dès
        // qu'une utilisation s'y adosse. Cette méthode n'avait aucun contrôle de statut, alors que
        // son pendant administrateur en avait un : l'omission était un oubli, pas une intention.
        Verdict montants = ModificationDossierPolicy.certificat(
                entity.getStatut(), utilisationsExistent, ChampDossier.MONTANT_DE_REFERENCE);
        if (montants.refuse()) {
            throw ApiException.conflict(ApiErrorCode.DEMANDE_NON_EDITABLE, montants.raison());
        }

        // Les soldes suivent leur propre régime, plus strict que celui des montants.
        boolean soldesModifiables = ModificationDossierPolicy.certificat(
                entity.getStatut(), utilisationsExistent, ChampDossier.SOLDE_ENGAGE).autorise();

        entity.setMontantCordon(request.getMontantCordon());
        entity.setMontantTVAInterieure(request.getMontantTVAInterieure());
        applyRecapFromMontantsRequest(entity, request, soldesModifiables);

        // La garde historique testait « != OUVERT », ce qui laissait MODIFIE et CLOTURE réécrire
        // des soldes déjà consommés.
        if (soldesModifiables) {
            // soldeCordon = b (droits hors TVA), pas b+d
            // Hors TVA : les taxes de consommation rejoignent les droits dans le solde cordon.
            BigDecimal droitsUpd = request.getDroitsEtTaxesDouaneHorsTva() != null
                    ? request.getDroitsEtTaxesDouaneHorsTva().add(nz(request.getTaxesConsommation()))
                    : request.getMontantCordon();
            if (entity.getSoldeCordon() == null || BigDecimal.ZERO.compareTo(entity.getSoldeCordon()) == 0) {
                entity.setSoldeCordon(droitsUpd);
            }
            if (entity.getSoldeTVA() == null || BigDecimal.ZERO.compareTo(entity.getSoldeTVA()) == 0) {
                entity.setSoldeTVA(request.getMontantTVAInterieure());
            }
            // Initialiser tvaImportationDouane si absent
            if (entity.getTvaImportationDouane() == null
                    || entity.getTvaImportationDouane().compareTo(BigDecimal.ZERO) == 0) {
                BigDecimal tvaAcc = entity.getTvaImportationDouaneAccordee();
                if (tvaAcc != null && tvaAcc.compareTo(BigDecimal.ZERO) > 0) {
                    entity.setTvaImportationDouane(tvaAcc);
                }
            }
        }

        assertRecapitulatifCoherence(entity);
    }

    private void applyRecapFromCreateRequest(CertificatCredit entity, CreateCertificatCreditRequest request) {
        if (entity == null || request == null) {
            return;
        }
        if (request.getValeurDouaneFournitures() != null) {
            entity.setValeurDouaneFournitures(request.getValeurDouaneFournitures());
        }
        if (request.getDroitsEtTaxesDouaneHorsTva() != null) {
            entity.setDroitsEtTaxesDouaneHorsTva(request.getDroitsEtTaxesDouaneHorsTva());
        }
        if (request.getTaxesConsommation() != null) {
            entity.setTaxesConsommation(request.getTaxesConsommation());
        }
        if (request.getTvaImportationDouane() != null) {
            entity.setTvaImportationDouaneAccordee(request.getTvaImportationDouane());
            entity.setTvaImportationDouane(request.getTvaImportationDouane());
        }
        if (request.getMontantMarcheHt() != null) {
            entity.setMontantMarcheHt(request.getMontantMarcheHt());
        }
        if (request.getTvaCollecteeTravaux() != null) {
            entity.setTvaCollecteeTravaux(request.getTvaCollecteeTravaux());
        }
    }

    /**
     * Écrit les lignes du récapitulatif.
     *
     * @param soldesModifiables commande la seule ligne qui soit à la fois un montant de référence
     *                          et un solde. {@code tvaImportationDouane} est le quota TVA
     *                          <em>restant</em>, que {@code liquiderDouane} décrémente à chaque
     *                          utilisation, tandis que {@code tvaImportationDouaneAccordee} est le
     *                          plafond figé. Les écrire tous deux à la même valeur sans condition
     *                          remettait le compteur au plafond sur un crédit déjà consommé — une
     *                          saisie de montants effaçait une dépense réelle.
     */
    private void applyRecapFromMontantsRequest(CertificatCredit entity,
                                               UpdateCertificatCreditMontantsRequest request,
                                               boolean soldesModifiables) {
        if (entity == null || request == null) {
            return;
        }
        if (request.getValeurDouaneFournitures() != null) {
            entity.setValeurDouaneFournitures(request.getValeurDouaneFournitures());
        }
        if (request.getDroitsEtTaxesDouaneHorsTva() != null) {
            entity.setDroitsEtTaxesDouaneHorsTva(request.getDroitsEtTaxesDouaneHorsTva());
        }
        if (request.getTaxesConsommation() != null) {
            entity.setTaxesConsommation(request.getTaxesConsommation());
        }
        if (request.getTvaImportationDouane() != null) {
            entity.setTvaImportationDouaneAccordee(request.getTvaImportationDouane());
            if (soldesModifiables) {
                entity.setTvaImportationDouane(request.getTvaImportationDouane());
            }
        }
        if (request.getMontantMarcheHt() != null) {
            entity.setMontantMarcheHt(request.getMontantMarcheHt());
        }
        if (request.getTvaCollecteeTravaux() != null) {
            entity.setTvaCollecteeTravaux(request.getTvaCollecteeTravaux());
        }
    }

    /** (d) utilisé pour les formules récap : accord figé, sinon anciennes lignes sans colonne accordee. */
    private static BigDecimal resolveTvaImportationDouanePourRecap(CertificatCredit c) {
        if (c == null) {
            return null;
        }
        if (c.getTvaImportationDouaneAccordee() != null) {
            return c.getTvaImportationDouaneAccordee();
        }
        return c.getTvaImportationDouane();
    }

    /**
     * Vérifie que le récapitulatif fiscal et les enveloppes agrégées disent la même chose.
     *
     * <p>Deux égalités : le crédit extérieur {@code montantCordon = b + c + d} — droits et taxes de
     * douane hors TVA, taxes de consommation, TVA à l'import — et le crédit intérieur net
     * {@code montantTVAInterieure = g − d}. Les taxes de consommation sont une <em>part</em> du
     * crédit extérieur, au même titre que les droits : un crédit de 200 peut se ventiler en 100 de
     * droits, 50 de TVA douane et 50 de taxes de consommation, et c'est cette ventilation qui doit
     * tomber juste avant que le DGTCP n'ouvre le certificat.
     *
     * <p>Une ligne laissée vide est une incohérence, pas une dispense : la version précédente ne
     * contrôlait rien tant que {@code b} ou {@code d} était nul, et la base en porte la trace — des
     * certificats ouverts dont le crédit extérieur n'est ventilé nulle part. Seules les taxes de
     * consommation admettent l'absence, lue comme zéro : la plupart des marchés n'en comportent pas.
     *
     * <p>La tolérance de {@link #RECAP_TOLERANCE_MRU} absorbe les arrondis de saisie, pas un écart
     * de ventilation.
     */
    /**
     * Applique au crédit le nouveau récapitulatif d'un avenant financier, et recalcule ses soldes.
     *
     * <p>Chemin dédié, et non {@code applyMontants} : {@code ModificationDossierPolicy} verrouille, à
     * raison, la saisie ordinaire des montants d'un crédit ouvert. Seule l'application d'un avenant
     * adopté y touche, avec la règle de l'équipe : le consommé est conservé, le restant remplacé
     * ({@link mr.gov.finances.sgci.domain.avenant.RecalculSoldesAvenant}). Le stock de TVA déductible
     * et les instantanés des utilisations passées ne bougent pas.
     */
    public void appliquerRecapitulatifAvenant(CertificatCredit c, mr.gov.finances.sgci.web.dto.ApplicationAvenantRequest r) {
        if (r == null) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Le nouveau récapitulatif du crédit est obligatoire pour appliquer un avenant financier");
        }
        var soldes = mr.gov.finances.sgci.domain.avenant.RecalculSoldesAvenant.recalculer(
                new mr.gov.finances.sgci.domain.avenant.RecalculSoldesAvenant.EtatCredit(
                        c.getMontantCordon(), c.getTvaImportationDouaneAccordee(), c.getSoldeCordon(),
                        c.getTvaImportationDouane(), c.getMontantTVAInterieure(), c.getSoldeTVA()),
                new mr.gov.finances.sgci.domain.avenant.RecalculSoldesAvenant.NouveauCredit(
                        r.getDroitsEtTaxesDouaneHorsTva(), r.getTaxesConsommation(),
                        r.getTvaImportationDouaneAccordee(), r.getMontantTVAInterieure()));
        if (r.getValeurDouaneFournitures() != null) {
            c.setValeurDouaneFournitures(r.getValeurDouaneFournitures());
        }
        if (r.getMontantMarcheHt() != null) {
            c.setMontantMarcheHt(r.getMontantMarcheHt());
        }
        c.setDroitsEtTaxesDouaneHorsTva(r.getDroitsEtTaxesDouaneHorsTva());
        c.setTaxesConsommation(r.getTaxesConsommation());
        c.setTvaImportationDouaneAccordee(r.getTvaImportationDouaneAccordee());
        c.setTvaCollecteeTravaux(r.getTvaCollecteeTravaux());
        c.setMontantCordon(r.getMontantCordon());
        c.setMontantTVAInterieure(r.getMontantTVAInterieure());
        assertRecapitulatifCoherence(c);
        c.setSoldeCordon(soldes.soldeCordon());
        c.setTvaImportationDouane(soldes.tvaImportationRestante());
        c.setSoldeTVA(soldes.soldeTVA());
    }

    private void assertRecapitulatifCoherence(CertificatCredit c) {
        if (c == null) {
            return;
        }
        BigDecimal b = c.getDroitsEtTaxesDouaneHorsTva();
        BigDecimal cons = c.getTaxesConsommation();
        BigDecimal d = resolveTvaImportationDouanePourRecap(c);
        BigDecimal g = c.getTvaCollecteeTravaux();
        BigDecimal mc = c.getMontantCordon();
        BigDecimal mt = c.getMontantTVAInterieure();
        if (mc != null && mc.signum() > 0) {
            if (b == null || d == null) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                        "Récapitulatif incomplet : le crédit extérieur (" + mc + ") doit être ventilé en "
                                + "droits et taxes de douane hors TVA (b), taxes de consommation (c) et TVA à "
                                + "l'import (d) — "
                                + (b == null ? "les droits et taxes de douane ne sont pas renseignés"
                                             : "la TVA à l'import n'est pas renseignée")
                                + ". Saisir zéro si la ligne est sans objet.");
            }
            BigDecimal e = b.add(nz(cons)).add(d);
            if (!approxEqual(e, mc)) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                        "Récapitulatif incohérent : le crédit extérieur (" + mc + ") doit égaler la somme "
                                + "des droits et taxes de douane (" + b + "), des taxes de consommation ("
                                + nz(cons) + ") et de la TVA à l'import (" + d + ") = "
                                + e.setScale(2, RoundingMode.HALF_UP) + ". Écart de "
                                + mc.subtract(e).abs().setScale(2, RoundingMode.HALF_UP) + ".");
            }
        }
        // La TVA nette (g - d) ne concerne que les dossiers comportant un crédit intérieur.
        // Quand celui-ci est nul, la ligne est sans objet et ne doit rien exiger.
        if (g != null && d != null && mt != null && mt.signum() > 0) {
            BigDecimal h = g.subtract(d);
            if (!approxEqual(h, mt)) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                        "Récapitulatif incohérent : montant TVA intérieure doit correspondre à la TVA nette (g − d) = "
                                + h.setScale(2, RoundingMode.HALF_UP) + " (montantTVAInterieure=" + mt + ")");
            }
        }
    }

    private static boolean approxEqual(BigDecimal x, BigDecimal y) {
        return x.subtract(y).abs().compareTo(RECAP_TOLERANCE_MRU) <= 0;
    }

    private void assertActorCanTransition(CertificatCredit entity, StatutCertificat to, AuthenticatedUser user) {
        if (user == null || user.getRole() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        StatutCertificat from = entity.getStatut();
        Role role = user.getRole();

        if (to == StatutCertificat.INCOMPLETE || to == StatutCertificat.A_RECONTROLER) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Transition manuelle vers " + to
                            + " interdite : ce statut est géré automatiquement par le système (via rejet temporaire / résolution de documents).");
        }

        if (to == StatutCertificat.EN_VALIDATION_PRESIDENT) {
            java.util.Set<Role> visasRequis = visaRequirementResolver.requiredRolesForCertificat(entity);
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Transition manuelle vers EN_VALIDATION_PRESIDENT interdite : "
                            + "ce statut est attribué automatiquement lorsque les visas requis " + visasRequis + " sont validés.");
        }

        // MODIFIE n'est posé que par l'application d'un avenant (AvenantService.appliquer), après
        // dépôt, prise en charge par la DGTCP et adoption par le Président. Cette route est ouverte
        // à « mise_en_place.submit », que détiennent les trois rôles d'autorité contractante : sans
        // ce garde, une AC pouvait déclarer un crédit « modifié » sans qu'aucun avenant existe.
        if (to == StatutCertificat.MODIFIE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Transition manuelle vers MODIFIE interdite : ce statut est posé par l'application "
                            + "d'un avenant adopté.");
        }

        // La clôture a son circuit propre — proposition puis approbation — qui vérifie
        // l'éligibilité du crédit. Cette route le contournait entièrement.
        if (to == StatutCertificat.CLOTURE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Transition manuelle vers CLOTURE interdite : la clôture passe par son circuit "
                            + "dédié (proposition puis approbation), qui vérifie l'éligibilité du crédit.");
        }

        if (to == StatutCertificat.EN_CONTROLE && entity.circuitTresor() && role != Role.DGTCP) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Le Trésor instruit seul ce dossier : la prise en charge revient à la DGTCP");
        }

        if (to == StatutCertificat.EN_CONTROLE) {
            if (role != Role.DGI && role != Role.DGD && role != Role.DGTCP) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                        "Seuls DGI, DGD ou DGTCP peuvent prendre en charge (ENVOYEE) ou remettre le certificat en contrôle");
            }
        }

        if (to == StatutCertificat.VALIDE_PRESIDENT && role != Role.PRESIDENT) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Seul le Président peut valider le certificat");
        }

        if (to == StatutCertificat.EN_OUVERTURE_DGTCP && role != Role.DGTCP) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Seul DGTCP peut passer en ouverture");
        }

        if (to == StatutCertificat.OUVERT) {
            boolean byPresident = role == Role.PRESIDENT
                    && (from == StatutCertificat.VALIDE_PRESIDENT || from == StatutCertificat.EN_VALIDATION_PRESIDENT);
            boolean byDgtcp = role == Role.DGTCP
                    && (from == StatutCertificat.EN_OUVERTURE_DGTCP);
            if (!byPresident && !byDgtcp) {
                throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                        "Seul le Président peut ouvrir le crédit après son visa, ou DGTCP après la phase EN_OUVERTURE_DGTCP");
            }
        }

        // L'entreprise n'annule pas la demande de mise en place : elle ne la dépose pas.
        if (to == StatutCertificat.ANNULE) {
            if (role != Role.AUTORITE_CONTRACTANTE && role != Role.AUTORITE_UPM
                    && role != Role.AUTORITE_UEP && role != Role.PRESIDENT) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Rôle non autorisé à annuler le certificat");
            }
        }
    }

    private void assertMiseEnPlaceTrigger(DemandeCorrection demandeCorrection) {
        if (demandeCorrection == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "La demande de correction est obligatoire pour la mise en place du crédit d'impôt");
        }
        // Une demande issue d'un avenant modifie le crédit existant : elle n'en ouvre pas un second.
        if (demandeCorrection.getId() != null && avenantRepository.existsByDemandeCorrectionId(demandeCorrection.getId())) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Cette demande de correction est issue d'un avenant : elle s'applique au crédit existant, "
                            + "par l'application de l'avenant, et ne met pas en place un nouveau crédit");
        }
        if (demandeCorrection.getMarche() == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le certificat doit être rattaché à un marché (via la demande de correction)");
        }

        StatutDemande statutDemande = demandeCorrection.getStatut();
        if (statutDemande != StatutDemande.ADOPTEE && statutDemande != StatutDemande.NOTIFIEE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "La demande de correction doit être visée (ADOPTEE/NOTIFIEE) avant la mise en place du crédit d'impôt");
        }

        if (demandeCorrection.getMarche().getDateSignature() == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le contrat (marché) doit être signé");
        }
    }

    private void assertMontantsRenseignes(CertificatCredit entity) {
        if (entity == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Certificat invalide");
        }
        java.util.Set<Role> requiredRoles = visaRequirementResolver.requiredRolesForCertificat(entity);
        boolean cordonRequis = requiredRoles.contains(Role.DGD);
        boolean tvaRequise = requiredRoles.contains(Role.DGI);
        if (cordonRequis) {
            if (entity.getMontantCordon() == null || entity.getMontantCordon().compareTo(BigDecimal.ZERO) < 0) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                        "Le montant cordon (crédit extérieur) doit être renseigné avant l'ouverture du crédit");
            }
        }
        if (tvaRequise) {
            if (entity.getMontantTVAInterieure() == null || entity.getMontantTVAInterieure().compareTo(BigDecimal.ZERO) < 0) {
                throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                        "Le montant TVA intérieure (crédit intérieur) doit être renseigné avant l'ouverture du crédit");
            }
        }
        assertRecapitulatifCoherence(entity);
    }

    private CertificatCreditDto toDto(CertificatCredit c) {
        Entreprise e = c.getEntreprise();
        Long demandeCorrectionId = c.getDemandeCorrection() != null ? c.getDemandeCorrection().getId() : null;
        AutoriteContractante autorite = c.getDemandeCorrection() != null ? c.getDemandeCorrection().getAutoriteContractante() : null;
        mr.gov.finances.sgci.domain.entity.Marche marche = c.getDemandeCorrection() != null
                ? c.getDemandeCorrection().getMarche() : null;
        Long marcheId = marche != null ? marche.getId() : null;
        BigDecimal bRec = c.getDroitsEtTaxesDouaneHorsTva();
        BigDecimal dPourRecap = resolveTvaImportationDouanePourRecap(c);
        BigDecimal dRestant = c.getTvaImportationDouane();
        BigDecimal gRec = c.getTvaCollecteeTravaux();
        BigDecimal consRec = c.getTaxesConsommation();
        BigDecimal creditExterieurRecap = null;
        if (bRec != null && dPourRecap != null) {
            creditExterieurRecap = bRec.add(dPourRecap).add(nz(consRec));
        }
        BigDecimal creditInterieurNetRecap = null;
        if (gRec != null && dPourRecap != null) {
            creditInterieurNetRecap = gRec.subtract(dPourRecap);
        }
        BigDecimal totalCreditImpotRecap = null;
        if (creditExterieurRecap != null && creditInterieurNetRecap != null) {
            totalCreditImpotRecap = creditExterieurRecap.add(creditInterieurNetRecap);
        }
        return CertificatCreditDto.builder()
                .id(c.getId())
                .numero(c.getNumero())
                .reference(c.getReference())
                .referenceDepot(c.getReferenceDepot())
                .dateEmission(c.getDateEmission())
                .dateValidite(c.getDateValidite())
                .dateMiseEnPlace(c.getDateMiseEnPlace())
                .montantCordon(c.getMontantCordon())
                .montantTVAInterieure(c.getMontantTVAInterieure())
                .soldeCordon(c.getSoldeCordon())
                .soldeTVA(c.getSoldeTVA())
                .valeurDouaneFournitures(c.getValeurDouaneFournitures())
                .droitsEtTaxesDouaneHorsTva(bRec)
                .taxesConsommation(consRec)
                .tvaImportationDouaneAccordee(c.getTvaImportationDouaneAccordee())
                .tvaImportationDouane(dRestant)
                .montantMarcheHt(c.getMontantMarcheHt())
                .tvaCollecteeTravaux(gRec)
                .creditExterieurRecap(creditExterieurRecap)
                .creditInterieurNetRecap(creditInterieurNetRecap)
                .totalCreditImpotRecap(totalCreditImpotRecap)
                .statut(c.getStatut())
                .circuitTresor(c.circuitTresor())
                .entrepriseId(e != null ? e.getId() : null)
                .entrepriseRaisonSociale(e != null ? e.getRaisonSociale() : null)
                .nifArchive(c.getNifArchive())
                .entitesManquantes(RattachementsManquants.de(c))
                .demandeCorrectionId(demandeCorrectionId)
                .demandeCorrectionReference(c.getDemandeCorrection() != null
                        ? (c.getDemandeCorrection().getReference() != null
                                ? c.getDemandeCorrection().getReference() : c.getDemandeCorrection().getNumero())
                        : null)
                .equipementsPresents(c.getDemandeCorrection() != null
                        ? c.getDemandeCorrection().getEquipementsPresents() : null)
                .marcheId(marcheId)
                .marcheNumero(marche != null ? marche.getNumeroMarche() : null)
                .marcheReference(marche != null ? marche.getReference() : null)
                .marcheIntitule(marche != null ? marche.getIntitule() : null)
                .autoriteContractanteNom(autorite != null ? autorite.getNom() : null)
                .autoriteContractanteMinistereTutelleNom(autorite != null ? autorite.getMinistereTutelleNom() : null)
                .autoriteContractanteMinistereTutelleCode(autorite != null ? autorite.getMinistereTutelleCode() : null)
                .build();
    }

    private void notifyCertificat(CertificatCredit certificat, StatutCertificat statut) {
        workflowNotificationHelper.certificatStatut(certificat, statut.name(), null, null);
    }
}
