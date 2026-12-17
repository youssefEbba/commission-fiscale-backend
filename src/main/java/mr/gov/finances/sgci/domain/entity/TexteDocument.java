package mr.gov.finances.sgci.domain.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;

/**
 * Un texte d'un document de sortie (lettre d'adoption, certificat de crédit d'impôt, certificats
 * d'utilisation), réécrit par la Commission.
 *
 * <p><b>Seuls les textes modifiés sont en base.</b> Le texte d'origine vit avec la mise en page,
 * dans l'écran qui produit le PDF : une ligne absente veut dire « texte d'origine », et la
 * supprimer suffit à le rétablir. Stocker aussi les textes d'origine les aurait figés au jour de la
 * mise en service : une correction livrée ensuite n'aurait jamais atteint les documents.
 */
@Entity
@Table(name = "texte_document")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class TexteDocument {

    /** Assez long pour le paragraphe de décision de la lettre d'adoption, borné pour rester un texte. */
    public static final int VALEUR_MAX = 2000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 64)
    private String cle;

    @Column(nullable = false, length = VALEUR_MAX)
    private String valeur;

    private Instant dateModification;

    /** Identifiant de connexion de l'auteur de la dernière modification. */
    @Column(length = 100)
    private String modifiePar;
}
