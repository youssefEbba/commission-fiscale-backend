package mr.gov.finances.sgci.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.messaging.Message;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;

import mr.gov.finances.sgci.domain.entity.Utilisateur;
import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.repository.UtilisateurRepository;
import mr.gov.finances.sgci.security.JwtService;

/** Un compte n'écoute que ses propres notifications et n'en émet aucune (27/12/2026). */
class StompJwtChannelInterceptorTest {

    private final JwtService jwt = mock(JwtService.class);
    private final UtilisateurRepository utilisateurs = mock(UtilisateurRepository.class);
    private final StompJwtChannelInterceptor intercepteur = new StompJwtChannelInterceptor(jwt, utilisateurs);
    private java.security.Principal moi;

    @BeforeEach
    void connecter() {
        when(jwt.isTokenValid("jeton")).thenReturn(true);
        when(jwt.extractUserId("jeton")).thenReturn(7L);
        when(jwt.extractUsername("jeton")).thenReturn("moi");
        when(jwt.extractRole("jeton")).thenReturn(Role.ENTREPRISE);
        Utilisateur compte = Utilisateur.builder().id(7L).actif(true).build();
        when(jwt.extractVersionSessions("jeton")).thenReturn(compte.versionSessionsCourante());
        when(utilisateurs.findById(7L)).thenReturn(Optional.of(compte));
        StompHeaderAccessor a = StompHeaderAccessor.create(StompCommand.CONNECT);
        a.setNativeHeader("Authorization", "Bearer jeton");
        a.setLeaveMutable(true);
        intercepteur.preSend(MessageBuilder.createMessage(new byte[0], a.getMessageHeaders()), null);
        moi = a.getUser();
        assertThat(moi).isNotNull();
    }

    @Test
    void sonPropreCanalEstPermis() {
        assertThat(intercepteur.preSend(trame(StompCommand.SUBSCRIBE, "/topic/notifications/user/7"), null)).isNotNull();
    }

    @ParameterizedTest
    @ValueSource(strings = {"/topic/notifications/user/8", "/topic/notifications/user/*", "/topic/**", "/topic/notifications/**",
            "/topic/notifications/user/{id}", "/topic/notifications/user/07"})
    void toutAutreCanalEstRefuse(String destination) {
        assertThatThrownBy(() -> intercepteur.preSend(trame(StompCommand.SUBSCRIBE, destination), null))
                .hasMessageContaining("refusé");
    }

    @Test
    void lEnvoiEstRefuse() {
        assertThatThrownBy(() -> intercepteur.preSend(trame(StompCommand.SEND, "/topic/notifications/user/8"), null))
                .hasMessageContaining("envoi non permis");
    }

    private Message<byte[]> trame(StompCommand commande, String destination) {
        StompHeaderAccessor a = StompHeaderAccessor.create(commande);
        a.setDestination(destination);
        a.setUser(moi);
        a.setLeaveMutable(true);
        return MessageBuilder.createMessage(new byte[0], a.getMessageHeaders());
    }
}
