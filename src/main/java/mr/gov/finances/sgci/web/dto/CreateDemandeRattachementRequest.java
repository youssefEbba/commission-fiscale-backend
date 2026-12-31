package mr.gov.finances.sgci.web.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.domain.enums.TypeEntiteRattachement;

/**
 * Dépôt d'une demande de rattachement, par une personne qui n'a pas encore de compte.
 *
 * <p>Lié en {@code multipart/form-data} : les justificatifs accompagnent ces champs dans la même
 * requête, chacun nommé par son code document.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CreateDemandeRattachementRequest {

    @NotBlank(message = "Le nom d'utilisateur est obligatoire")
    @jakarta.validation.constraints.Size(max = 50, message = "Texte trop long (50 caractères au plus)")
    private String username;

    /** Même règle que « Mon profil » et l'administration : 8 caractères au moins (recette, R36). */
    @NotBlank(message = "Le mot de passe est obligatoire")
    @jakarta.validation.constraints.Size(min = 8, max = 72, message = "Le mot de passe doit contenir de 8 à 72 caractères")
    private String password;

    @NotBlank(message = "Le nom complet est obligatoire")
    @jakarta.validation.constraints.Size(max = 150, message = "Texte trop long (150 caractères au plus)")
    private String nomComplet;

    /** Obligatoire : c'est par là que la décision du Président est communiquée. */
    @NotBlank(message = "L'adresse e-mail est obligatoire")
    @Email(message = "Adresse e-mail invalide")
    @jakarta.validation.constraints.Size(max = 150, message = "Texte trop long (150 caractères au plus)")
    private String email;

    @jakarta.validation.constraints.Size(max = 50, message = "Texte trop long (50 caractères au plus)")
    private String telephone;

    @NotNull(message = "La qualité demandée est obligatoire")
    private Role roleDemande;

    @NotNull(message = "Le type d'entité est obligatoire")
    private TypeEntiteRattachement typeEntite;

    /**
     * Entité choisie dans le référentiel. Laissée vide, la demande doit décrire l'entité à créer.
     */
    private Long entiteId;

    // ── descriptif d'une entité absente du référentiel ─────────────────────────────────────────

    @jakarta.validation.constraints.Size(max = 250, message = "Texte trop long (250 caractères au plus)")
    private String entiteNom;
    @jakarta.validation.constraints.Size(max = 50, message = "Texte trop long (50 caractères au plus)")
    private String entiteSigle;
    @jakarta.validation.constraints.Size(max = 32, message = "Texte trop long (32 caractères au plus)")
    private String entiteNif;
    @jakarta.validation.constraints.Size(max = 250, message = "Texte trop long (250 caractères au plus)")
    private String entiteAdresse;
    @jakarta.validation.constraints.Size(max = 250, message = "Texte trop long (250 caractères au plus)")
    private String entiteActivite;
    @jakarta.validation.constraints.Size(max = 250, message = "Texte trop long (250 caractères au plus)")
    private String entiteMinistereTutelle;
}
