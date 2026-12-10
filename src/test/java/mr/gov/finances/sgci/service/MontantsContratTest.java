package mr.gov.finances.sgci.service;

import mr.gov.finances.sgci.domain.entity.Marche;
import mr.gov.finances.sgci.web.exception.ApiException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Montant HT + montant du crédit d'impôt = montant TTC. */
class MontantsContratTest {

    @Test
    void htEtCredit_donnentLeTtc() {
        Marche m = marche("1000", null, "180");
        MontantsContrat.completerEtVerifier(m);
        assertThat(m.getMontantContratTtc()).isEqualByComparingTo("1180");
    }

    @Test
    void htEtTtc_donnentLeCredit() {
        Marche m = marche("1000", "1180", null);
        MontantsContrat.completerEtVerifier(m);
        assertThat(m.getMontantCreditImpot()).isEqualByComparingTo("180");
    }

    @Test
    void lesTroisConcordants_sontAcceptes() {
        Marche m = marche("1000", "1180", "180");
        MontantsContrat.completerEtVerifier(m);
        assertThat(m.getMontantContratTtc()).isEqualByComparingTo("1180");
    }

    @Test
    void lesTroisDiscordants_sontRefuses() {
        assertThatThrownBy(() -> MontantsContrat.completerEtVerifier(marche("1000", "1200", "180")))
                .isInstanceOf(ApiException.class).hasMessageContaining("égal au montant TTC");
    }

    @Test
    void unTtcInferieurAuHt_estRefuse() {
        assertThatThrownBy(() -> MontantsContrat.completerEtVerifier(marche("1000", "900", null)))
                .isInstanceOf(ApiException.class);
    }

    @Test
    void leHtSeul_resteAccepte() {
        Marche m = marche("1000", null, null);
        MontantsContrat.completerEtVerifier(m);
        assertThat(m.getMontantContratTtc()).isNull();
        assertThat(m.getMontantCreditImpot()).isNull();
    }

    private static Marche marche(String ht, String ttc, String credit) {
        Marche m = new Marche();
        m.setMontantContratHt(new BigDecimal(ht));
        m.setMontantContratTtc(ttc != null ? new BigDecimal(ttc) : null);
        m.setMontantCreditImpot(credit != null ? new BigDecimal(credit) : null);
        return m;
    }
}
