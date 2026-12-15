package mr.gov.finances.sgci.web.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Réponse à la création d'un compte d'agent.
 *
 * <p>{@code motDePasseProvisoire} n'est renseigné que si le courriel n'a pas pu partir (messagerie
 * désactivée ou en échec) : c'est alors la seule occasion de le connaître, et celui qui a créé le
 * compte doit le transmettre à l'agent. Il n'est jamais enregistré ni journalisé en clair.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CompteAgentCreeDto {

    private UtilisateurDto utilisateur;
    private boolean emailEnvoye;
    private String motDePasseProvisoire;
}
