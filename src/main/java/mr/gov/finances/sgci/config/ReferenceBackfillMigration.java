package mr.gov.finances.sgci.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.DemandeCorrection;
import mr.gov.finances.sgci.domain.entity.Marche;
import mr.gov.finances.sgci.domain.entity.TransfertCredit;
import mr.gov.finances.sgci.domain.entity.SousTraitance;
import mr.gov.finances.sgci.domain.entity.ClotureCredit;
import mr.gov.finances.sgci.domain.entity.UtilisationCredit;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.DemandeCorrectionRepository;
import mr.gov.finances.sgci.repository.MarcheRepository;
import mr.gov.finances.sgci.repository.TransfertCreditRepository;
import mr.gov.finances.sgci.repository.SousTraitanceRepository;
import mr.gov.finances.sgci.repository.ClotureCreditRepository;
import mr.gov.finances.sgci.repository.UtilisationCreditRepository;
import mr.gov.finances.sgci.service.ReferenceSequenceGenerator;
import mr.gov.finances.sgci.service.archive.ImportArchiveCreditService;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Comparator;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Function;

/**
 * Backfill de la colonne {@code reference} (format {@code PREFIXE-NNNN-MM-AAAA}) pour les lignes créées
 * avant l'introduction des références lisibles. Les lignes déjà pourvues sont ignorées ; la numérotation
 * réutilise {@link ReferenceSequenceGenerator} afin de rester cohérente avec les créations futures.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class ReferenceBackfillMigration {

    private final DemandeCorrectionRepository demandeCorrectionRepository;
    private final CertificatCreditRepository certificatCreditRepository;
    private final MarcheRepository marcheRepository;
    private final UtilisationCreditRepository utilisationCreditRepository;
    private final TransfertCreditRepository transfertCreditRepository;
    private final SousTraitanceRepository sousTraitanceRepository;
    private final ClotureCreditRepository clotureCreditRepository;
    private final ReferenceSequenceGenerator referenceSequenceGenerator;

    @Transactional
    public void migrateIfNeeded() {
        referencesDesCreditsRepris();

        backfill("DemandeCorrection", ReferenceSequenceGenerator.PREFIX_DEMANDE_CORRECTION,
                demandeCorrectionRepository.findAll(),
                DemandeCorrection::getId, DemandeCorrection::getReference,
                DemandeCorrection::setReference, demandeCorrectionRepository::save);

        backfill("CertificatCredit", ReferenceSequenceGenerator.PREFIX_CERTIFICAT,
                certificatCreditRepository.findAll(),
                CertificatCredit::getId, CertificatCredit::getReference,
                CertificatCredit::setReference, certificatCreditRepository::save);

        backfill("Marche", ReferenceSequenceGenerator.PREFIX_MARCHE,
                marcheRepository.findAll(),
                Marche::getId, Marche::getReference,
                Marche::setReference, marcheRepository::save);

        backfill("UtilisationCredit", ReferenceSequenceGenerator.PREFIX_UTILISATION,
                utilisationCreditRepository.findAll(),
                UtilisationCredit::getId, UtilisationCredit::getReference,
                UtilisationCredit::setReference, utilisationCreditRepository::save);

        referencesDesTransfertsRepris();
        backfill("TransfertCredit", ReferenceSequenceGenerator.PREFIX_TRANSFERT,
                transfertCreditRepository.findAll(),
                TransfertCredit::getId, TransfertCredit::getReference,
                TransfertCredit::setReference, transfertCreditRepository::save);

        backfill("SousTraitance", ReferenceSequenceGenerator.PREFIX_SOUS_TRAITANCE,
                sousTraitanceRepository.findAll(),
                SousTraitance::getId, SousTraitance::getReference,
                SousTraitance::setReference, sousTraitanceRepository::save);

        backfill("ClotureCredit", ReferenceSequenceGenerator.PREFIX_CLOTURE,
                clotureCreditRepository.findAll(),
                ClotureCredit::getId, ClotureCredit::getReference,
                ClotureCredit::setReference, clotureCreditRepository::save);
    }

    /** Les transferts repris de l'archive avant l'ajout de la référence reçoivent {@code ARCHIVE-TR-…}. */
    private void referencesDesTransfertsRepris() {
        for (TransfertCredit t : transfertCreditRepository.findAll()) {
            if (isBlank(t.getReference()) && t.getCertificatCredit() != null) {
                String ref = ImportArchiveCreditService.referenceTransfertArchive(t.getCertificatCredit());
                if (ref != null) {
                    t.setReference(ref);
                    transfertCreditRepository.save(t);
                }
            }
        }
    }

    /**
     * Un crédit repris de l'archive porte le N° Credit du fichier. Les crédits repris avant cette règle
     * avaient reçu une référence de crédit nouveau (CR-…) ou n'en avaient pas : elle est remplacée par le
     * numéro « ARCHIVE-… », que NumerotationDossiersMigration ramène ensuite au N° Credit seul (02/2026).
     * Une référence déjà ramenée au N° Credit n'est plus touchée.
     */
    private void referencesDesCreditsRepris() {
        int count = 0;
        for (CertificatCredit c : certificatCreditRepository.findAll()) {
            String numero = c.getNumero();
            String reference = c.getReference();
            if (numero != null && numero.startsWith(ImportArchiveCreditService.PREFIXE_NUMERO)
                    && (isBlank(reference) || reference.startsWith(ReferenceSequenceGenerator.PREFIX_CERTIFICAT + "-"))) {
                c.setReference(numero);
                certificatCreditRepository.save(c);
                count++;
            }
        }
        if (count > 0) {
            log.info("CertificatCredit : {} crédit(s) repris de l'archive renommé(s) « ARCHIVE-… »", count);
        }
    }

    private <T> void backfill(String entityName, String prefix, List<T> all,
                              Function<T, Long> idGetter,
                              Function<T, String> referenceGetter,
                              BiConsumer<T, String> referenceSetter,
                              java.util.function.Consumer<T> saver) {
        List<T> toBackfill = all.stream()
                .filter(e -> isBlank(referenceGetter.apply(e)))
                .sorted(Comparator.comparing(idGetter, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();
        if (toBackfill.isEmpty()) {
            return;
        }
        int count = 0;
        for (T entity : toBackfill) {
            referenceSetter.accept(entity, referenceSequenceGenerator.next(prefix));
            saver.accept(entity);
            count++;
        }
        log.info("{}: {} référence(s) générée(s) par backfill (préfixe {})", entityName, count, prefix);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
