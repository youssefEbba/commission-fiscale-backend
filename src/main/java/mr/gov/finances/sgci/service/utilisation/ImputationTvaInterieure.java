package mr.gov.finances.sgci.service.utilisation;

import java.math.BigDecimal;

/**
 * Imputation d'une TVA intérieure sur le crédit intérieur, selon la méthode de l'ancienne
 * application, arrêtée avec la DGTCP et validée par la Commission fiscale en décembre 2026.
 *
 * <p>Le crédit intérieur est la TVA nette à payer. Toute TVA, de décompte ou de facture d'achat
 * local, en est retirée telle quelle : aucune TVA déductible n'est soustraite, la TVA payée en
 * douane ayant déjà été retirée du solde de TVA du cordon. Si le solde ne suffit pas, il est
 * utilisé jusqu'à zéro et l'entreprise paie le reste.
 *
 * <p>Vérifiée sur les 30 crédits repris de l'archive : crédit intérieur initial − total des TVA
 * intérieures redonne, au centime près, le solde intérieur affiché par l'ancienne application.
 *
 * <p>Seule source de ce calcul : l'apurement, la correction du Président, le rejeu des relevés
 * d'archive et la migration des soldes existants passent tous par {@link #imputer}.
 */
public record ImputationTvaInterieure(BigDecimal tvaNette, BigDecimal creditUtilise,
                                      BigDecimal paiementEntreprise, BigDecimal soldeApres) {

    public static ImputationTvaInterieure imputer(BigDecimal soldeAvant, BigDecimal tva) {
        BigDecimal solde = soldeAvant != null ? soldeAvant : BigDecimal.ZERO;
        BigDecimal montant = tva != null ? tva : BigDecimal.ZERO;
        if (montant.signum() <= 0) {
            return new ImputationTvaInterieure(montant, BigDecimal.ZERO, BigDecimal.ZERO, solde);
        }
        if (solde.compareTo(montant) >= 0) {
            return new ImputationTvaInterieure(montant, montant, BigDecimal.ZERO, solde.subtract(montant));
        }
        BigDecimal utilise = solde.max(BigDecimal.ZERO);
        return new ImputationTvaInterieure(montant, utilise, montant.subtract(utilise), solde.subtract(utilise));
    }
}
