package mr.gov.finances.sgci.service;

import mr.gov.finances.sgci.web.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** Lecture des réponses des deux services de change extérieurs, sur un serveur simulé. */
class ServicesDeChangeTest {

    // ── taux de change (open.er-api.com) ───────────────────────────────────────────────────────

    @Test
    void leTauxDUneDeviseSeLitDansLaReponse() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer serveur = MockRestServiceServer.bindTo(builder).build();
        TauxChangeService service = tauxChange(builder);
        serveur.expect(requestTo("https://change.test/latest/MRU"))
                .andRespond(withSuccess("{\"result\":\"success\",\"rates\":{\"EUR\":0.0231,\"USD\":0.025}}", MediaType.APPLICATION_JSON));

        assertThat(service.getTaux(" eur ")).isEqualByComparingTo("0.0231");
        serveur.verify();
    }

    @Test
    void uneDeviseAbsenteOuUnServiceEnPanneSontSignales() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer serveur = MockRestServiceServer.bindTo(builder).build();
        TauxChangeService service = tauxChange(builder);
        serveur.expect(requestTo("https://change.test/latest/MRU"))
                .andRespond(withSuccess("{\"rates\":{\"EUR\":0.0231}}", MediaType.APPLICATION_JSON));
        serveur.expect(requestTo("https://change.test/latest/MRU")).andRespond(withServerError());

        assertThatThrownBy(() -> service.getTaux("XAF"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(404));
        assertThatThrownBy(() -> service.getTaux("EUR"))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(503));
        assertThatThrownBy(() -> service.getTaux(" "))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(400));
    }

    // ── conversion (exchangerate.host) ─────────────────────────────────────────────────────────

    @Test
    void sansCleLaConversionEstRefuseeSansAppel() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer serveur = MockRestServiceServer.bindTo(builder).build();
        ForexService service = forex(builder, "");

        assertThatThrownBy(() -> service.convert("EUR", "MRU", BigDecimal.TEN))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Clé API");
        serveur.verify();
    }

    @Test
    void laConversionRendLeResultatOuLeMessageDuService() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer serveur = MockRestServiceServer.bindTo(builder).build();
        ForexService service = forex(builder, "cle-test");
        serveur.expect(requestTo("https://fx.test/convert?access_key=cle-test&from=EUR&to=MRU&amount=10"))
                .andRespond(withSuccess("{\"success\":true,\"result\":432.5}", MediaType.APPLICATION_JSON));
        serveur.expect(requestTo("https://fx.test/convert?access_key=cle-test&from=EUR&to=MRU&amount=1"))
                .andRespond(withSuccess("{\"success\":false,\"error\":{\"info\":\"Quota dépassé\"}}", MediaType.APPLICATION_JSON));

        assertThat(service.convert("eur", "mru", BigDecimal.TEN)).isEqualByComparingTo("432.5");
        assertThatThrownBy(() -> service.getRate("EUR", "MRU"))
                .isInstanceOf(ApiException.class)
                .hasMessageContaining("Quota dépassé");
        serveur.verify();
    }

    private static TauxChangeService tauxChange(RestClient.Builder builder) {
        TauxChangeService service = new TauxChangeService(builder);
        ReflectionTestUtils.setField(service, "base", "MRU");
        ReflectionTestUtils.setField(service, "url", "https://change.test/latest/{base}");
        return service;
    }

    private static ForexService forex(RestClient.Builder builder, String cle) {
        ForexService service = new ForexService(builder);
        ReflectionTestUtils.setField(service, "baseUrl", "https://fx.test");
        ReflectionTestUtils.setField(service, "accessKey", cle);
        return service;
    }
}
