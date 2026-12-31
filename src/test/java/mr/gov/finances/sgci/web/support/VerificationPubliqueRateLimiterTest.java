package mr.gov.finances.sgci.web.support;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;

class VerificationPubliqueRateLimiterTest {

    /** nginx ajoute l'adresse réelle à la fin : ce que le client écrit devant ne compte pas. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "41.188.1.2|41.188.1.2",
            "1.1.1.1, 41.188.1.2|41.188.1.2",
            "1.1.1.1, 41.188.1.2, 172.18.0.1|41.188.1.2",
            "10.0.0.5, 172.18.0.1|10.0.0.5",
            "172.40.0.1, 192.168.1.1|172.40.0.1"})
    void lAdresseReelleEstRetenue(String entete, String attendue) {
        MockHttpServletRequest r = new MockHttpServletRequest();
        r.addHeader("X-Forwarded-For", entete);
        assertThat(VerificationPubliqueRateLimiter.adresseAppelante(r)).isEqualTo(attendue);
    }

    @Test
    void chaqueFamilleDeRoutesASonCompteur() {
        VerificationPubliqueRateLimiter limiteur = new VerificationPubliqueRateLimiter();
        for (int i = 0; i < 3; i++) {
            assertThat(limiteur.autorise("41.188.1.2", "inscription", 3)).isTrue();
        }
        assertThat(limiteur.autorise("41.188.1.2", "inscription", 3)).isFalse();
        assertThat(limiteur.autorise("41.188.1.2", "suivi", 3)).isTrue();
        assertThat(limiteur.autorise("41.188.1.3", "inscription", 3)).isTrue();
    }
}
