package mr.gov.finances.sgci.domain.entity;

import jakarta.persistence.*;
import lombok.*;

@Entity
@Table(name = "devise")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class Devise {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 10)
    private String code;

    @Column(nullable = false)
    private String libelle;

    private String symbole;

    /**
     * Désactivée : conservée pour les dossiers qui la citent, mais plus proposée dans les listes de
     * choix. {@code null} vaut actif (lignes antérieures à la colonne).
     */
    private Boolean actif;

    public boolean estActive() {
        return !Boolean.FALSE.equals(actif);
    }
}
