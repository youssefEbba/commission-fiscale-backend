package mr.gov.finances.sgci.service.archive;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import mr.gov.finances.sgci.domain.entity.AutoriteContractante;
import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.Convention;
import mr.gov.finances.sgci.domain.entity.DemandeCorrection;
import mr.gov.finances.sgci.domain.entity.Entreprise;
import mr.gov.finances.sgci.domain.entity.Marche;
import mr.gov.finances.sgci.domain.enums.AuditAction;
import mr.gov.finances.sgci.repository.AutoriteContractanteRepository;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.ConventionRepository;
import mr.gov.finances.sgci.repository.DossierGedRepository;
import mr.gov.finances.sgci.repository.EntrepriseRepository;
import mr.gov.finances.sgci.repository.MarcheRepository;
import mr.gov.finances.sgci.repository.UtilisationCreditRepository;
import mr.gov.finances.sgci.service.AuditService;
import mr.gov.finances.sgci.service.RattachementsManquants;
import mr.gov.finances.sgci.web.dto.archive.ArchiveCreditAdminDtos.CompletionRequest;
import mr.gov.finances.sgci.web.dto.archive.ArchiveCreditAdminDtos.CreditARattacherDto;
import mr.gov.finances.sgci.web.dto.archive.ReleveArchiveDto;
import mr.gov.finances.sgci.web.exception.ApiErrorCode;
import mr.gov.finances.sgci.web.exception.ApiException;

/**
 * Rattachement après coup des crédits repris de l'ancienne application.
 *
 * <p>Le fichier de l'ancienne application ne donne que le NIF et la référence du marché. Un crédit est
 * donc repris même quand l'entreprise, l'autorité contractante, la convention ou le marché ne sont pas
 * encore connus ici ; il se consulte et se calcule, et seule la première utilisation attend
 * l'entreprise. Ce service complète ce qui manque : automatiquement quand une entreprise est
 * enregistrée avec le NIF du crédit, ou à la main, champ par champ.
 *
 * <p>Compléter n'est pas corriger : un rattachement déjà posé ne se change que par
 * {@link ArchiveCreditAdminService#corrigerRattachement}, réservé à l'administrateur, avec un motif.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RattachementArchiveService {

    private final CertificatCreditRepository certificatRepository;
    private final EntrepriseRepository entrepriseRepository;
    private final AutoriteContractanteRepository autoriteRepository;
    private final ConventionRepository conventionRepository;
    private final MarcheRepository marcheRepository;
    private final UtilisationCreditRepository utilisationRepository;
    private final DossierGedRepository dossierRepository;
    private final ImportArchiveCreditService importService;
    private final ImportArchiveLotService lotService;
    private final AuditService auditService;

    // ------------------------------------------------------------------
    // Consultation
    // ------------------------------------------------------------------

    /** Crédits repris auxquels il manque au moins une entité, ceux sans entreprise d'abord. */
    @Transactional(readOnly = true)
    public List<CreditARattacherDto> aRattacher() {
        List<CreditARattacherDto> liste = new ArrayList<>();
        for (CertificatCredit c : certificatRepository.findByNumeroStartingWith(ImportArchiveCreditService.PREFIXE_NUMERO)) {
            List<String> manquants = RattachementsManquants.de(c);
            if (!manquants.isEmpty()) {
                liste.add(versDto(c, manquants));
            }
        }
        liste.sort(java.util.Comparator
                .comparing((CreditARattacherDto d) -> d.getEntrepriseId() != null)
                .thenComparing(CreditARattacherDto::getDateCredit,
                        java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())));
        return liste;
    }

    private CreditARattacherDto versDto(CertificatCredit c, List<String> manquants) {
        DemandeCorrection d = c.getDemandeCorrection();
        Entreprise e = c.getEntreprise();
        AutoriteContractante ac = d != null ? d.getAutoriteContractante() : null;
        Convention conv = d != null ? d.getConvention() : null;
        Marche m = d != null ? d.getMarche() : null;
        return CreditARattacherDto.builder()
                .certificatId(c.getId())
                .reference(c.getReference() != null ? c.getReference() : c.getNumero())
                .statut(c.getStatut() != null ? c.getStatut().name() : null)
                .dateCredit(c.getDateMiseEnPlace())
                .nif(c.getNifArchive())
                .referenceMarche(d != null ? d.getIntituleMarche() : null)
                .montantDouanier(c.getMontantCordon())
                .montantInterieur(c.getMontantTVAInterieure())
                .soldeDroits(c.getSoldeCordon())
                .soldeTvaImportation(c.getTvaImportationDouane())
                .soldeInterieur(c.getSoldeTVA())
                .entrepriseId(e != null ? e.getId() : null)
                .entrepriseRaisonSociale(e != null ? e.getRaisonSociale() : null)
                .autoriteContractanteId(ac != null ? ac.getId() : null)
                .autoriteContractanteNom(ac != null ? ac.getNom() : null)
                .conventionId(conv != null ? conv.getId() : null)
                .conventionReference(conv != null ? conv.getReference() : null)
                .marcheId(m != null ? m.getId() : null)
                .marcheNumero(m != null ? m.getNumeroMarche() : null)
                .manquants(manquants)
                .build();
    }

    // ------------------------------------------------------------------
    // Rattachement automatique
    // ------------------------------------------------------------------

    /**
     * Une entreprise vient d'être enregistrée ou de recevoir son NIF : les crédits repris qui portent ce
     * NIF et n'ont pas encore d'entreprise lui sont rattachés.
     *
     * @return nombre de crédits rattachés
     */
    @Transactional
    public int rattacherParNif(Entreprise entreprise) {
        String nif = entreprise != null ? ImportArchiveCreditService.normaliserNif(entreprise.getNif()) : null;
        if (nif == null) {
            return 0;
        }
        int faits = 0;
        for (CertificatCredit c : certificatRepository.findByEntrepriseIsNullAndNifArchiveIsNotNull()) {
            if (nif.equals(ImportArchiveCreditService.normaliserNif(c.getNifArchive()))) {
                appliquer(c, entreprise, null, null, null, "NIF");
                tracer(c, Map.of("entrepriseId", entreprise.getId(), "source", "NIF"), "Rattachement automatique par le NIF");
                faits++;
            }
        }
        if (faits > 0) {
            log.info("Reprise d'archive : {} crédit(s) rattaché(s) à l'entreprise {} par le NIF", faits, entreprise.getId());
        }
        return faits;
    }

    /** Nombre de crédits repris, encore sans entreprise, qui portent ce NIF. */
    @Transactional(readOnly = true)
    public int creditsEnAttente(String nif) {
        String cherche = ImportArchiveCreditService.normaliserNif(nif);
        if (cherche == null) {
            return 0;
        }
        return (int) certificatRepository.findByEntrepriseIsNullAndNifArchiveIsNotNull().stream()
                .filter(c -> cherche.equals(ImportArchiveCreditService.normaliserNif(c.getNifArchive())))
                .count();
    }

    /**
     * Relance le rapprochement automatique de tous les crédits repris encore incomplets, par exemple
     * après la création d'entreprises, d'autorités ou de marchés. Ne remplit que ce qui manque.
     *
     * @return nombre de crédits complétés, au moins en partie
     */
    @Transactional
    public int rapprocherTout() {
        ImportArchiveCreditService.ContexteRapprochement contexte = importService.contexteRapprochement();
        int completes = 0;
        for (CertificatCredit c : certificatRepository.findByNumeroStartingWith(ImportArchiveCreditService.PREFIXE_NUMERO)) {
            List<String> avant = RattachementsManquants.de(c);
            DemandeCorrection demande = c.getDemandeCorrection();
            if (avant.isEmpty() || demande == null) {
                continue;
            }
            ReleveArchiveDto releve = lotService.releveDuCertificat(c.getId()).orElseGet(ReleveArchiveDto::new);
            if (releve.getNif() == null) {
                releve.setNif(c.getNifArchive());
            }
            if (releve.getReferenceMarche() == null) {
                releve.setReferenceMarche(demande.getIntituleMarche());
            }
            releve.setEntrepriseRapprocheeId(null);
            releve.setMarcheRapprocheId(null);
            releve.setAutoriteRapprocheeId(null);
            importService.rapprocher(releve, contexte);

            Entreprise entreprise = c.getEntreprise() == null && releve.getEntrepriseRapprocheeId() != null
                    ? entrepriseRepository.findById(releve.getEntrepriseRapprocheeId()).orElse(null) : null;
            Marche marche = demande.getMarche() == null && releve.getMarcheRapprocheId() != null
                    ? marcheRepository.findById(releve.getMarcheRapprocheId()).orElse(null) : null;
            if (marche != null && (marche.getDemandeCorrection() != null || contredit(marche, demande))) {
                marche = null;
            }
            AutoriteContractante autorite = null;
            if (demande.getAutoriteContractante() == null) {
                if (marche != null && marche.autoriteEffective() != null) {
                    autorite = marche.autoriteEffective();
                } else if (releve.getAutoriteRapprocheeId() != null) {
                    autorite = autoriteRepository.findById(releve.getAutoriteRapprocheeId()).orElse(null);
                }
            }
            Convention convention = null;
            if (demande.getConvention() == null) {
                AutoriteContractante effective = autorite != null ? autorite : demande.getAutoriteContractante();
                if (marche != null && marche.getConvention() != null) {
                    convention = marche.getConvention();
                } else if (effective != null) {
                    Long unique = importService.conventionUnique(effective.getId(), contexte);
                    convention = unique != null ? conventionRepository.findById(unique).orElse(null) : null;
                }
            }
            if (entreprise == null && autorite == null && convention == null && marche == null) {
                continue;
            }
            appliquer(c, entreprise, autorite, convention, marche, "AUTO");
            Map<String, Object> trace = new LinkedHashMap<>();
            trace.put("manquaient", avant);
            trace.put("entrepriseId", entreprise != null ? entreprise.getId() : null);
            trace.put("autoriteContractanteId", autorite != null ? autorite.getId() : null);
            trace.put("conventionId", convention != null ? convention.getId() : null);
            trace.put("marcheId", marche != null ? marche.getId() : null);
            tracer(c, trace, "Rapprochement automatique");
            completes++;
        }
        return completes;
    }

    /** Le marché retrouvé est porté par une autre autorité que celle déjà rattachée au crédit. */
    private static boolean contredit(Marche marche, DemandeCorrection demande) {
        AutoriteContractante duMarche = marche.autoriteEffective();
        return duMarche != null && demande.getAutoriteContractante() != null
                && !duMarche.getId().equals(demande.getAutoriteContractante().getId());
    }

    // ------------------------------------------------------------------
    // Rattachement à la main
    // ------------------------------------------------------------------

    /** Remplit ce qui manque au crédit ; un champ absent de la demande reste tel quel. */
    @Transactional
    public CreditARattacherDto completer(Long certificatId, CompletionRequest req) {
        CertificatCredit c = certificatRepository.findById(certificatId)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND,
                        "Certificat de crédit non trouvé : " + certificatId));
        if (!ArchiveCreditAdminService.estArchive(c) || c.getDemandeCorrection() == null) {
            throw ApiException.conflict(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Seul un crédit repris de l'ancienne application se rattache ici.");
        }
        DemandeCorrection demande = c.getDemandeCorrection();
        if (req == null || (req.getEntrepriseId() == null && req.getAutoriteContractanteId() == null
                && req.getConventionId() == null && req.getMarcheId() == null)) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Choisissez au moins une entité à rattacher.");
        }

        Entreprise entreprise = entreprise(req.getEntrepriseId());
        AutoriteContractante autorite = autorite(req.getAutoriteContractanteId());
        Convention convention = convention(req.getConventionId());
        Marche marche = marche(req.getMarcheId());

        refuserChangement("L'entreprise", id(c.getEntreprise()), id(entreprise));
        refuserChangement("L'autorité contractante", id(demande.getAutoriteContractante()), id(autorite));
        refuserChangement("La convention", id(demande.getConvention()), id(convention));
        refuserChangement("Le marché", demande.getMarche() != null ? demande.getMarche().getId() : null,
                marche != null ? marche.getId() : null);

        if (entreprise != null && c.getEntreprise() == null && c.getNifArchive() != null
                && !Boolean.TRUE.equals(req.getConfirmerNifDifferent())) {
            String attendu = ImportArchiveCreditService.normaliserNif(c.getNifArchive());
            if (attendu != null && !attendu.equals(ImportArchiveCreditService.normaliserNif(entreprise.getNif()))) {
                throw ApiException.conflict(ApiErrorCode.NIF_DIFFERENT,
                        "Le NIF de l'entreprise choisie (" + (entreprise.getNif() != null ? entreprise.getNif() : "aucun")
                                + ") n'est pas celui du crédit (" + c.getNifArchive() + "). Confirmez si c'est bien le titulaire.");
            }
        }

        // Le marché et la convention disent souvent l'autorité : on la reprend quand elle manque.
        AutoriteContractante effective = autorite != null ? autorite : demande.getAutoriteContractante();
        if (effective == null && marche != null) {
            effective = autorite = marche.autoriteEffective();
        }
        if (effective == null && convention != null) {
            effective = autorite = convention.getAutoriteContractante();
        }
        if (convention == null && demande.getConvention() == null && marche != null && marche.getConvention() != null
                && (effective == null || marche.getConvention().relieeA(effective.getId()))) {
            convention = marche.getConvention();
        }
        verifierCoherence(demande, effective, convention != null ? convention : demande.getConvention(), marche);

        List<String> avant = RattachementsManquants.de(c);
        appliquer(c, entreprise, autorite, convention, marche, "MANUEL");
        Map<String, Object> trace = new LinkedHashMap<>();
        trace.put("manquaient", avant);
        trace.put("entrepriseId", id(c.getEntreprise()));
        trace.put("autoriteContractanteId", id(demande.getAutoriteContractante()));
        trace.put("conventionId", id(demande.getConvention()));
        trace.put("marcheId", marche != null ? marche.getId() : null);
        tracer(c, trace, "Rattachement d'un crédit repris");

        return versDto(c, RattachementsManquants.de(c));
    }

    /** L'autorité, la convention et le marché d'un même crédit doivent aller ensemble. */
    void verifierCoherence(DemandeCorrection demande, AutoriteContractante autorite, Convention convention, Marche marche) {
        if (convention != null && autorite != null && !convention.relieeA(autorite.getId())) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "La convention « " + convention.getReference() + " » n'est pas rattachée à l'autorité contractante choisie.");
        }
        if (marche != null && marche.getDemandeCorrection() != null
                && !marche.getDemandeCorrection().getId().equals(demande.getId())) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT,
                    "Le marché « " + marche.getNumeroMarche() + " » est déjà rattaché à un autre dossier.");
        }
    }

    // ------------------------------------------------------------------
    // Écriture, partagée avec la correction administrateur
    // ------------------------------------------------------------------

    /** Pose les entités données sur le crédit, sa demande, ses utilisations, son dossier et ses crédits de lot. */
    void appliquer(CertificatCredit c, Entreprise entreprise, AutoriteContractante autorite,
                   Convention convention, Marche marche, String source) {
        DemandeCorrection demande = c.getDemandeCorrection();
        if (entreprise != null) {
            c.setEntreprise(entreprise);
            // Une utilisation déposée par un sous-traitant garde le sien : seules celles de l'ancien titulaire suivent.
            utilisationRepository.findByCertificatCreditId(c.getId()).stream()
                    .filter(u -> u.getEntreprise() == null || u.getOrigineArchiveLibelle() != null)
                    .forEach(u -> u.setEntreprise(entreprise));
            if (demande != null) {
                demande.setEntreprise(entreprise);
                dossierRepository.findByDemandeCorrectionId(demande.getId())
                        .ifPresent(d -> d.setEntreprise(entreprise));
            }
        }
        if (demande != null) {
            if (autorite != null) {
                demande.setAutoriteContractante(autorite);
            }
            if (convention != null) {
                demande.setConvention(convention);
            }
            if (marche != null) {
                marche.setDemandeCorrection(demande);
                demande.setMarche(marche);
                if (marche.getConvention() == null) {
                    marche.setConvention(demande.getConvention());
                }
                marcheRepository.save(marche);
            }
        }
        certificatRepository.saveAndFlush(c);
        lotService.reporterRattachementPartiel(c.getId(), entreprise, autorite, convention, marche, source);
    }

    private void tracer(CertificatCredit c, Map<String, Object> details, String motif) {
        auditService.log(AuditAction.UPDATE, "CertificatCredit", String.valueOf(c.getId()), details, motif);
    }

    // ------------------------------------------------------------------
    // Outils
    // ------------------------------------------------------------------

    private static void refuserChangement(String quoi, Long actuel, Long voulu) {
        if (actuel != null && voulu != null && !Objects.equals(actuel, voulu)) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT, quoi
                    + " de ce crédit est déjà rattaché(e) : l'administrateur peut le corriger, avec un motif.");
        }
    }

    Entreprise entreprise(Long id) {
        return id == null ? null : entrepriseRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Entreprise non trouvée : " + id));
    }

    AutoriteContractante autorite(Long id) {
        return id == null ? null : autoriteRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND,
                        "Autorité contractante non trouvée : " + id));
    }

    Convention convention(Long id) {
        return id == null ? null : conventionRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Convention non trouvée : " + id));
    }

    Marche marche(Long id) {
        return id == null ? null : marcheRepository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Marché non trouvé : " + id));
    }

    private static Long id(Entreprise e) {
        return e != null ? e.getId() : null;
    }

    private static Long id(AutoriteContractante a) {
        return a != null ? a.getId() : null;
    }

    private static Long id(Convention c) {
        return c != null ? c.getId() : null;
    }
}
