package mr.gov.finances.sgci.web.dto;

import lombok.*;

import java.time.Instant;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DossierGedDto {

    private Long id;
    private String reference;
    private Long entrepriseId;
    private Long certificatId;
    /**
     * Statut du crédit rattaché : le dossier ne se dit « crédit mis en place » qu'une fois le crédit
     * ouvert, pas dès le dépôt de la mise en place (recette, R48).
     */
    private mr.gov.finances.sgci.domain.enums.StatutCertificat certificatStatut;
    /** Référence lisible de la demande de correction, pour l'en-tête du dossier. */
    private String demandeCorrectionReference;
    private Long demandeCorrectionId;
    private Instant dateCreation;
    private List<DossierEtapeGed> etapes;
}
