package mr.gov.finances.sgci.web.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class DeviseDto {
    private Long id;
    private String code;
    private String libelle;
    private String symbole;
    /** Faux pour une devise désactivée (retirée des listes de choix). */
    private Boolean actif;
}
