package mr.gov.finances.sgci.domain.circuit;

import mr.gov.finances.sgci.domain.entity.UtilisationCredit;
import mr.gov.finances.sgci.domain.entity.UtilisationDouaniere;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;

/**
 * Le délai laissé à la Douane pour valider le bulletin de liquidation (note de service « Manuel des
 * procédures essentielles », P5, version du 23 décembre 2026) : 48 heures, à défaut desquelles le
 * système valide.
 *
 * <p>Il court du dépôt, et repart quand le dossier revient à la Douane après un rejet temporaire ou
 * quand le déposant modifie sa demande : la Douane a toujours 48 heures sur le contenu qu'elle voit.
 * Il ne court pas pendant qu'une pièce est attendue de l'entreprise.
 */
@Component
public class DelaiValidationDouane {

    /** Statuts où le dossier attend la validation de la Douane. */
    public static final Set<StatutUtilisation> ATTENTE_DOUANE =
            EnumSet.of(StatutUtilisation.DEMANDEE, StatutUtilisation.A_RECONTROLER);

    private final Duration delai;

    public DelaiValidationDouane(@Value("${sgci.douane.validation-bulletin.heures:48}") long heures) {
        this.delai = Duration.ofHours(heures);
    }

    /** Le bulletin de ce dossier attend-il la validation de la Douane ? */
    public static boolean attendLaDouane(UtilisationCredit u) {
        return u instanceof UtilisationDouaniere && u.circuitTresor() && ATTENTE_DOUANE.contains(u.getStatut());
    }

    /**
     * Efface la validation précédente et, si le dossier attend la Douane, ouvre un nouveau délai.
     * À appeler après chaque changement de statut ou de contenu qui remet le bulletin en cause.
     */
    public void ouvrir(UtilisationCredit u) {
        u.setDateValidationDgd(null);
        u.setValidationDgdPar(null);
        u.setValidationDgdAutomatique(null);
        u.setDateLimiteValidationDgd(attendLaDouane(u) ? Instant.now().plus(delai) : null);
    }

    /**
     * L'échéance. Un dossier déposé avant cette règle n'en a pas : elle s'ouvre à la mise en service
     * ({@link #ouvrir}), pour 48 heures entières. La compter du dépôt aurait validé d'un coup, sans que la
     * Douane les voie, tous les bulletins en attente le jour où la règle entre en service (27/12/2026).
     */
    public Instant echeance(UtilisationCredit u) {
        return u.getDateLimiteValidationDgd();
    }

    public boolean echu(UtilisationCredit u, Instant maintenant) {
        Instant echeance = echeance(u);
        return attendLaDouane(u) && echeance != null && !echeance.isAfter(maintenant);
    }
}
