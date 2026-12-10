package mr.gov.finances.sgci.service;

import mr.gov.finances.sgci.domain.MontantsTexte;
import mr.gov.finances.sgci.domain.entity.Marche;
import mr.gov.finances.sgci.web.exception.ApiErrorCode;
import mr.gov.finances.sgci.web.exception.ApiException;

import java.math.BigDecimal;

/**
 * Règle des montants du contrat : montant HT + montant du crédit d'impôt = montant TTC.
 *
 * <p>Deux montants connus suffisent : le troisième est déduit (TTC = HT + crédit, ou crédit =
 * TTC − HT). Les trois saisis doivent concorder, au centime près. Seul le HT est obligatoire,
 * comme avant : un contrat sans TTC ni crédit reste accepté.
 */
public final class MontantsContrat {

    private static final BigDecimal TOLERANCE = new BigDecimal("0.01");

    private MontantsContrat() {
    }

    public static void completerEtVerifier(Marche marche) {
        BigDecimal ht = marche.getMontantContratHt();
        BigDecimal ttc = marche.getMontantContratTtc();
        BigDecimal credit = marche.getMontantCreditImpot();
        if (credit != null && credit.signum() < 0) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Le montant du crédit d'impôt ne peut pas être négatif");
        }
        if (ht == null) {
            return;
        }
        if (credit != null && ttc == null) {
            marche.setMontantContratTtc(ht.add(credit));
            return;
        }
        if (credit == null && ttc != null) {
            BigDecimal deduit = ttc.subtract(ht);
            if (deduit.signum() < 0) {
                throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                        "Le montant TTC ne peut pas être inférieur au montant HT");
            }
            marche.setMontantCreditImpot(deduit);
            return;
        }
        if (credit != null && ht.add(credit).subtract(ttc).abs().compareTo(TOLERANCE) > 0) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Montant HT + montant du crédit d'impôt doit être égal au montant TTC ("
                            + MontantsTexte.mru(ht) + " + " + MontantsTexte.mru(credit) + " ≠ "
                            + MontantsTexte.mru(ttc) + ")");
        }
    }
}
