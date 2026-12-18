package mr.gov.finances.sgci.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.service.NumerotationDossiersService;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * Passage de l'existant à la numérotation de l'ancienne application (voir
 * {@link NumerotationDossiersService}) :
 * <ol>
 *   <li>les crédits repris de l'archive prennent leur N° Credit sans préfixe ({@code ARCHIVE-02/2026}
 *       affiché {@code 02/2026}) ;</li>
 *   <li>les crédits déjà ouverts dans l'application reçoivent, dans l'ordre de leur ouverture, les
 *       numéros qui suivent le dernier de l'archive pour leur année ; leur référence de dépôt est gardée ;</li>
 *   <li>leur demande de correction prend le même numéro ({@code DC 52/2026}) ;</li>
 *   <li>leurs utilisations déposées reçoivent leur rang ({@code UT 3/52/2026}) : celui du relevé pour
 *       une ligne d'archive, l'ordre du dépôt pour les autres.</li>
 * </ol>
 *
 * <p>Idempotente : un dossier déjà numéroté n'est pas touché. Passe après les références de dépôt
 * (ReferenceBackfillMigration, appelée par DataInitializer) et la méthode de calcul (130).
 */
@Component
@RequiredArgsConstructor
@Slf4j
@Order(140)
public class NumerotationDossiersMigration implements ApplicationRunner {

    /** Statuts d'un crédit déjà ouvert (le circuit Trésor ouvre à la transmission au Président). */
    private static final Set<StatutCertificat> OUVERTS = EnumSet.of(
            StatutCertificat.EN_OUVERTURE_DGTCP, StatutCertificat.OUVERT,
            StatutCertificat.MODIFIE, StatutCertificat.CLOTURE);

    private final CertificatCreditRepository certificatRepository;
    private final NumerotationDossiersService numerotation;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        List<CertificatCredit> tous = certificatRepository.findAll();

        int archives = 0;
        for (CertificatCredit c : tous) {
            if (NumerotationDossiersService.numeroArchive(c) != null
                    && !NumerotationDossiersService.estNumeroCredit(c.getReference())) {
                numerotation.numeroterCredit(c);
                archives++;
            }
        }

        List<CertificatCredit> aNumeroter = tous.stream()
                .filter(c -> !NumerotationDossiersService.estArchive(c))
                .filter(c -> !NumerotationDossiersService.estNumeroCredit(c.getReference()))
                .filter(NumerotationDossiersMigration::dejaOuvert)
                .sorted(Comparator.comparing(NumerotationDossiersMigration::dateOuverture)
                        .thenComparing(CertificatCredit::getId))
                .toList();
        for (CertificatCredit c : aNumeroter) {
            numerotation.numeroterCredit(c, dateOuverture(c).atZone(ZoneOffset.UTC).getYear());
        }

        int utilisations = 0;
        for (CertificatCredit c : tous) {
            if (NumerotationDossiersService.estNumeroCredit(c.getReference())) {
                // Demande de correction d'un crédit déjà numéroté lors d'un passage précédent.
                numerotation.numeroterCredit(c);
                utilisations += numerotation.numeroterUtilisationsDuCredit(c);
            }
        }

        if (archives + aNumeroter.size() + utilisations > 0) {
            log.info("Numérotation des dossiers : {} crédit(s) repris renommé(s), {} crédit(s) de l'application "
                    + "numéroté(s), {} utilisation(s) numérotée(s)", archives, aNumeroter.size(), utilisations);
        }
    }

    static boolean dejaOuvert(CertificatCredit c) {
        if (OUVERTS.contains(c.getStatut())) {
            return true;
        }
        if (c.getStatut() == StatutCertificat.EN_VALIDATION_PRESIDENT && c.circuitTresor()) {
            return true;   // ouvert par le Trésor, en attente de la signature du Président
        }
        return c.getStatut() == StatutCertificat.ANNULE && c.getDateMiseEnPlace() != null;
    }

    private static Instant dateOuverture(CertificatCredit c) {
        if (c.getDateMiseEnPlace() != null) {
            return c.getDateMiseEnPlace();
        }
        return c.getDateEmission() != null ? c.getDateEmission() : Instant.now();
    }
}
