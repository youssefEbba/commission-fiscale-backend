package mr.gov.finances.sgci.web.dto;

import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import mr.gov.finances.sgci.domain.enums.TypeAvenant;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * Correction d'un avenant par son déposant, tant qu'il est déposé. Le crédit et le marché ne
 * changent pas : pour un autre crédit, on retire l'avenant et on en dépose un nouveau.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ModifierAvenantRequest {

    @NotNull(message = "Le type d'avenant est obligatoire")
    private TypeAvenant type;

    private String motif;

    private Instant dateSignature;

    /** Obligatoires pour un avenant financier : le nouveau crédit extérieur et intérieur demandés. */
    private BigDecimal creditExterieurPropose;
    private BigDecimal creditInterieurPropose;
}
