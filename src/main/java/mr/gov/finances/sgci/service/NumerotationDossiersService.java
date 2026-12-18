package mr.gov.finances.sgci.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.DemandeCorrection;
import mr.gov.finances.sgci.domain.entity.UtilisationCredit;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.DemandeCorrectionRepository;
import mr.gov.finances.sgci.repository.LotImportArchiveCreditRepository;
import mr.gov.finances.sgci.repository.UtilisationCreditRepository;
import mr.gov.finances.sgci.service.archive.ImportArchiveCreditService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Numérotation des dossiers sur le modèle de l'ancienne application, demandée par la Commission
 * (décembre 2026).
 *
 * <ul>
 *   <li>Le crédit reçoit à son ouverture le numéro suivant de l'année : {@code 52/2026}. Les crédits se
 *       suivent sans trou, dans l'ordre de leur ouverture, après le dernier numéro de l'archive.</li>
 *   <li>Sa demande de correction prend le même numéro : {@code DC 52/2026}. La mise en place est le
 *       crédit lui-même (l'écran l'affiche {@code DM 52/2026}).</li>
 *   <li>Chaque utilisation déposée reçoit son rang dans le crédit : {@code UT 3/52/2026}.</li>
 * </ul>
 *
 * <p>Avant l'ouverture, les dossiers gardent la référence de leur dépôt ({@code DC-0012-12-2026},
 * {@code CR-0003-12-2026}). Quand le numéro arrive, elle passe dans {@code referenceDepot} : les pièces
 * déjà produites la portent, et la recherche la retrouve.
 *
 * <p>« Ouverture » s'entend au sens du manuel : la DGTCP ouvre le crédit et transmet le certificat au
 * Président. Le numéro doit exister à ce moment, puisqu'il est imprimé sur le certificat à signer.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NumerotationDossiersService {

    /** Numéro d'un crédit : {@code 52/2026} (le relevé d'archive écrit aussi {@code 1/2026}). */
    public static final Pattern NUMERO_CREDIT = Pattern.compile("^(\\d{1,5})/(\\d{4})$");
    /** Rang lu dans le libellé d'archive « UT 13 | 13/147/2022 ». */
    private static final Pattern RANG_ARCHIVE = Pattern.compile("^\\s*UT\\s*0*(\\d{1,5})\\b", Pattern.CASE_INSENSITIVE);

    public static final String PREFIXE_DEMANDE = "DC ";
    public static final String PREFIXE_UTILISATION = "UT ";

    private final ReferenceSequenceGenerator sequences;
    private final CertificatCreditRepository certificatRepository;
    private final DemandeCorrectionRepository demandeRepository;
    private final UtilisationCreditRepository utilisationRepository;
    private final LotImportArchiveCreditRepository lotRepository;

    public static boolean estNumeroCredit(String reference) {
        return reference != null && NUMERO_CREDIT.matcher(reference).matches();
    }

    /** Numéro d'un crédit repris : le N° Credit du relevé, sans le préfixe interne « ARCHIVE- ». */
    public static String numeroArchive(CertificatCredit c) {
        String numero = c.getNumero();
        if (numero == null || !numero.startsWith(ImportArchiveCreditService.PREFIXE_NUMERO)) {
            return null;
        }
        String base = numero.substring(ImportArchiveCreditService.PREFIXE_NUMERO.length()).trim();
        return estNumeroCredit(base) ? base : null;
    }

    public static boolean estArchive(CertificatCredit c) {
        return c.getNumero() != null && c.getNumero().startsWith(ImportArchiveCreditService.PREFIXE_NUMERO);
    }

    // ── Crédit ─────────────────────────────────────────────────────────────────────────────────

    /** Numérote le crédit à son ouverture (année en cours). Sans effet s'il a déjà son numéro. */
    @Transactional
    public void numeroterCredit(CertificatCredit credit) {
        numeroterCredit(credit, LocalDate.now(ZoneOffset.UTC).getYear());
    }

    /** Numérote le crédit dans l'année donnée (reprise de l'existant : année de son ouverture). */
    @Transactional
    public void numeroterCredit(CertificatCredit credit, int annee) {
        if (!estNumeroCredit(credit.getReference())) {
            String numeroArchive = numeroArchive(credit);
            if (numeroArchive == null && estArchive(credit)) {
                return;   // relevé sans N° Credit exploitable : la référence « ARCHIVE-… » reste
            }
            String numero = numeroArchive != null ? numeroArchive : prochainNumeroCredit(annee);
            if (numeroArchive != null && certificatRepository.existsByReference(numeroArchive)) {
                log.warn("Crédit {} : le numéro d'archive {} est déjà porté par un autre crédit, référence inchangée",
                        credit.getId(), numeroArchive);
                return;
            }
            if (numeroArchive == null && credit.getReference() != null) {
                credit.setReferenceDepot(credit.getReference());
            }
            credit.setReference(numero);
            certificatRepository.saveAndFlush(credit);
        }
        numeroterDemande(credit);
    }

    private String prochainNumeroCredit(int annee) {
        long n = sequences.nextAvecPlancher("CREDIT-" + annee, dernierNumeroConnu(annee));
        return String.format("%02d/%d", n, annee);
    }

    /**
     * Plus grand numéro de l'année déjà connu : crédits de l'application, crédits repris
     * ({@code ARCHIVE-51/2026}) et relevés analysés mais pas encore importés, pour qu'un relevé importé
     * plus tard ne tombe pas sur un numéro déjà donné.
     */
    public long dernierNumeroConnu(int annee) {
        String suffixe = "%/" + annee;
        long max = 0;
        for (List<String> source : List.of(certificatRepository.referencesFinissantPar(suffixe),
                certificatRepository.numerosFinissantPar(suffixe),
                lotRepository.numerosCreditFinissantPar(suffixe))) {
            for (String valeur : source) {
                max = Math.max(max, rang(valeur, annee));
            }
        }
        return max;
    }

    private static long rang(String valeur, int annee) {
        if (valeur == null) {
            return 0;
        }
        String v = valeur.trim();
        if (v.startsWith(ImportArchiveCreditService.PREFIXE_NUMERO)) {
            v = v.substring(ImportArchiveCreditService.PREFIXE_NUMERO.length()).trim();
        }
        Matcher m = NUMERO_CREDIT.matcher(v);
        return m.matches() && Integer.parseInt(m.group(2)) == annee ? Long.parseLong(m.group(1)) : 0;
    }

    // ── Demande de correction ──────────────────────────────────────────────────────────────────

    /** La demande de correction d'un crédit numéroté prend son numéro : {@code DC 52/2026}. */
    private void numeroterDemande(CertificatCredit credit) {
        DemandeCorrection demande = credit.getDemandeCorrection();
        if (demande == null || !estNumeroCredit(credit.getReference())) {
            return;
        }
        String cible = PREFIXE_DEMANDE + credit.getReference();
        if (cible.equals(demande.getReference())) {
            return;
        }
        if (demande.getReference() != null && demande.getReference().startsWith(PREFIXE_DEMANDE)) {
            // Déjà numérotée par un autre crédit de la même demande (crédit annulé puis remis en place).
            return;
        }
        if (demandeRepository.existsByReference(cible)) {
            log.warn("Demande {} : la référence {} est déjà prise, référence inchangée", demande.getId(), cible);
            return;
        }
        if (demande.getReference() != null && demande.getReferenceDepot() == null) {
            demande.setReferenceDepot(demande.getReference());
        }
        demande.setReference(cible);
        demandeRepository.saveAndFlush(demande);
    }

    // ── Utilisations ───────────────────────────────────────────────────────────────────────────

    /** Donne son rang à une utilisation déposée : {@code UT 3/52/2026}. Sans effet sur un brouillon. */
    @Transactional
    public void numeroterUtilisation(UtilisationCredit u) {
        if (u.getRangCredit() != null || u.getStatut() == StatutUtilisation.BROUILLON) {
            return;
        }
        CertificatCredit credit = u.getCertificatCredit();
        if (credit == null || !estNumeroCredit(credit.getReference())) {
            return;
        }
        Integer max = utilisationRepository.maxRangCredit(credit.getId());
        int rang = (int) sequences.nextAvecPlancher("UT-C" + credit.getId(), max == null ? 0 : max);
        appliquerRang(u, credit, rang);
    }

    private void appliquerRang(UtilisationCredit u, CertificatCredit credit, int rang) {
        if (u.getReference() != null && u.getReferenceDepot() == null) {
            u.setReferenceDepot(u.getReference());
        }
        u.setRangCredit(rang);
        u.setReference(PREFIXE_UTILISATION + rang + "/" + credit.getReference());
        utilisationRepository.saveAndFlush(u);
    }

    /**
     * Rangs des utilisations d'un crédit numéroté : d'abord les lignes de l'archive avec le rang de leur
     * libellé (« UT 13 | … »), puis les autres dans l'ordre du dépôt. Idempotent.
     *
     * @return nombre d'utilisations numérotées
     */
    @Transactional
    public int numeroterUtilisationsDuCredit(CertificatCredit credit) {
        if (!estNumeroCredit(credit.getReference())) {
            return 0;
        }
        List<UtilisationCredit> toutes = utilisationRepository.findByCertificatCreditId(credit.getId());
        Set<Integer> pris = new HashSet<>();
        toutes.stream().map(UtilisationCredit::getRangCredit).filter(r -> r != null).forEach(pris::add);
        int faites = 0;
        for (UtilisationCredit u : toutes) {
            if (u.getRangCredit() != null || u.getOrigineArchiveLibelle() == null) {
                continue;
            }
            Matcher m = RANG_ARCHIVE.matcher(u.getOrigineArchiveLibelle());
            if (m.find()) {
                int rang = Integer.parseInt(m.group(1));
                if (rang > 0 && pris.add(rang)) {
                    appliquerRang(u, credit, rang);
                    faites++;
                }
            }
        }
        List<UtilisationCredit> restantes = toutes.stream()
                .filter(u -> u.getRangCredit() == null && u.getStatut() != StatutUtilisation.BROUILLON)
                .sorted(Comparator.comparing(UtilisationCredit::getDateDemande,
                                Comparator.nullsLast(Comparator.<Instant>naturalOrder()))
                        .thenComparing(UtilisationCredit::getId))
                .toList();
        for (UtilisationCredit u : restantes) {
            numeroterUtilisation(u);
            faites++;
        }
        return faites;
    }
}
