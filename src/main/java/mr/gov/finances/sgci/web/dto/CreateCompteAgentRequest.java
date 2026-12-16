package mr.gov.finances.sgci.web.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import mr.gov.finances.sgci.domain.enums.Role;

/**
 * Création du compte d'un agent de l'administration (DGD, DGI, DGTCP, DGB, Président, administrateur,
 * commission relais). Les comptes d'entreprise et d'autorité contractante passent par le
 * rattachement ou la fiche de l'entité.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CreateCompteAgentRequest {

    @NotBlank(message = "L'identifiant est obligatoire")
    @Size(min = 3, max = 50, message = "L'identifiant doit contenir entre 3 et 50 caractères")
    private String username;

    @NotBlank(message = "Le nom complet est obligatoire")
    @Size(max = 255)
    private String nomComplet;

    /** Obligatoire : le mot de passe provisoire y est envoyé. */
    @NotBlank(message = "L'adresse e-mail est obligatoire")
    @Email(message = "Adresse e-mail invalide")
    private String email;

    @NotNull(message = "Le rôle est obligatoire")
    private Role role;
}
