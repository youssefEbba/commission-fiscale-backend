package mr.gov.finances.sgci.web.dto.archive;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Correction et suppression d'un crédit repris de l'archive ({@code /api/archive/credits/{certificatId}}),
 * réservées à l'administrateur ({@code archive.import}).
 */
public final class ArchiveCreditAdminDtos {

    private ArchiveCreditAdminDtos() {
    }

    /**
     * Le rattachement voulu. Le marché est facultatif ({@code null} = aucun marché) ; une entreprise, une
     * autorité ou une convention absente laisse celle du crédit telle quelle.
     */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class RattachementRequest {
        private Long entrepriseId;
        private Long autoriteContractanteId;
        private Long conventionId;
        private Long marcheId;
        @NotBlank
        private String motif;
    }

    /** Entités à ajouter à un crédit repris qui ne les a pas encore ; chaque champ est facultatif. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class CompletionRequest {
        private Long entrepriseId;
        private Long autoriteContractanteId;
        private Long conventionId;
        private Long marcheId;
        /** L'entreprise choisie n'a pas le NIF du crédit, et c'est voulu. */
        private Boolean confirmerNifDifferent;
    }

    /** Un crédit repris auquel il manque une entité. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class CreditARattacherDto {
        private Long certificatId;
        private String reference;
        private String statut;
        private Instant dateCredit;
        /** NIF et marché tels que l'ancienne application les écrivait. */
        private String nif;
        private String referenceMarche;
        private BigDecimal montantDouanier;
        private BigDecimal montantInterieur;
        private BigDecimal soldeDroits;
        private BigDecimal soldeTvaImportation;
        private BigDecimal soldeInterieur;
        private Long entrepriseId;
        private String entrepriseRaisonSociale;
        private Long autoriteContractanteId;
        private String autoriteContractanteNom;
        private Long conventionId;
        private String conventionReference;
        private Long marcheId;
        private String marcheNumero;
        /** ENTREPRISE, AUTORITE, CONVENTION, MARCHE. */
        private List<String> manquants;
    }

    /** Un crédit d'archive : son rattachement actuel et ce qu'une suppression effacerait. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class ArchiveCreditDto {
        private Long certificatId;
        private String reference;
        private Long demandeCorrectionId;

        private Long entrepriseId;
        private String entrepriseRaisonSociale;
        private String entrepriseNif;
        private Long autoriteContractanteId;
        private String autoriteContractanteNom;
        private Long conventionId;
        private String conventionReference;
        private String conventionIntitule;
        private Long marcheId;
        private String marcheNumero;
        /** Le marché a été créé par l'import : la suppression le supprime aussi. */
        private boolean marcheCreeParImport;

        private SuppressionApercu suppression;
    }

    /** Ce que « Supprimer définitivement » efface, pour que la confirmation le dise. */
    @Data
    @NoArgsConstructor
    @AllArgsConstructor
    @Builder
    public static class SuppressionApercu {
        /** Utilisations reprises de l'archive. */
        private long utilisationsArchive;
        /** Utilisations créées dans l'application après l'import. */
        private long utilisationsApplication;
        private long transferts;
        private long avenants;
        private long sousTraitances;
        private long clotures;
        /** Pièces jointes de toutes ces demandes (certificat, utilisations, transfert, avenants…). */
        private long pieces;
        private long lignesStockTva;
        private long echanges;
        /** Crédits de lot qui redeviendront importables. */
        private long creditsDeLot;
    }
}
