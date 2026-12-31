package mr.gov.finances.sgci.service.utilisation;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import mr.gov.finances.sgci.domain.circuit.DelaiValidationDouane;
import mr.gov.finances.sgci.repository.UtilisationCreditRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

import java.time.Instant;

/**
 * Valide les bulletins de liquidation que la Douane n'a pas examinés dans les 48 heures (note de
 * service, P5). Chaque dossier a sa propre transaction : un dossier en erreur n'arrête pas les autres.
 *
 * <p>{@code sgci.douane.validation-bulletin.automatique=false} suspend le passage automatique ; la
 * validation par la Douane reste alors attendue sans limite de temps.
 */
@Slf4j
@Configuration
@EnableScheduling
@RequiredArgsConstructor
@ConditionalOnProperty(name = "sgci.douane.validation-bulletin.automatique", havingValue = "true", matchIfMissing = true)
public class ValidationAutomatiqueBulletinJob {

    private final UtilisationCreditRepository repository;
    private final UtilisationCreditOperations operations;

    @Scheduled(initialDelayString = "${sgci.douane.validation-bulletin.demarrage-ms:60000}",
            fixedDelayString = "${sgci.douane.validation-bulletin.intervalle-ms:300000}")
    public void validerLesBulletinsEchus() {
        int ouverts = operations.ouvrirDelaisManquants();
        if (ouverts > 0) {
            log.info("{} bulletin(s) déposé(s) avant la règle des 48 heures : délai de la Douane ouvert maintenant", ouverts);
        }
        Instant maintenant = Instant.now();
        for (Long id : repository.findIdsBulletinsEchus(DelaiValidationDouane.ATTENTE_DOUANE, maintenant)) {
            try {
                if (operations.validerBulletinAutomatiquement(id, maintenant)) {
                    log.info("Utilisation {} : bulletin validé automatiquement, délai de la Douane dépassé", id);
                }
            } catch (RuntimeException e) {
                log.error("Utilisation {} : validation automatique du bulletin impossible", id, e);
            }
        }
    }
}
