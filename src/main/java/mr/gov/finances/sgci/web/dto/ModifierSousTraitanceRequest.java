package mr.gov.finances.sgci.web.dto;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;

/** Correction d'une demande de sous-traitance par l'entreprise titulaire, avant la décision de la DGTCP. */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ModifierSousTraitanceRequest {

    @NotNull(message = "L'entreprise sous-traitante est obligatoire")
    private Long sousTraitantEntrepriseId;

    private Boolean contratEnregistre;

    private BigDecimal volumes;

    private BigDecimal quantites;
}
