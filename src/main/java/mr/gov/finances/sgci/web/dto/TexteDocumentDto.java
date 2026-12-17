package mr.gov.finances.sgci.web.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;

/** Un texte de document réécrit par la Commission, tel que l'écran le lit pour produire le PDF. */
@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TexteDocumentDto {

    private String cle;

    private String valeur;

    private Instant dateModification;

    private String modifiePar;
}
