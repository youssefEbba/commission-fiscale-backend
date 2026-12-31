package mr.gov.finances.sgci.domain.circuit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Le circuit « Trésor » s'applique-t-il aux nouveaux dépôts ?
 *
 * <p>Notes du client de décembre 2026 : le Trésor (DGTCP) instruit seul le certificat de crédit
 * d'impôt, les autres membres sont notifiés et le Président signe. Pour l'utilisation, la note
 * de service du 23 décembre 2026 ajoute la validation du bulletin par la Douane et le visa de la DGI
 * sur la TVA intérieure. Le marqueur est posé sur un dossier quand il quitte le brouillon ; les dossiers déjà déposés gardent l'ancien
 * circuit jusqu'à leur terme.
 *
 * <p>{@code sgci.circuit-tresor.actif} (vrai par défaut) permet de suspendre le nouveau circuit sans
 * redéploiement du code. Les tests historiques le coupent pour continuer de prouver l'ancien circuit.
 */
@Component
public class CircuitTresorActivation {

    private final boolean actif;

    public CircuitTresorActivation(@Value("${sgci.circuit-tresor.actif:true}") boolean actif) {
        this.actif = actif;
    }

    /** Valeur du marqueur {@code circuitTresor} pour un dossier qui quitte le brouillon. */
    public Boolean marqueurDepot() {
        return actif;
    }
}
