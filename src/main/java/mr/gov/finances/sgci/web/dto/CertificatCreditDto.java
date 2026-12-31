package mr.gov.finances.sgci.web.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;

import java.math.BigDecimal;
import java.time.Instant;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CertificatCreditDto {

    private Long id;
    private String numero;
    /** Référence lisible standardisée (ex. CR-01/2025). */
    private String reference;
    /** Référence du dépôt, remplacée par le numéro du crédit (ex. {@code CR-0003-12-2026} devenue {@code 52/2026}). */
    private String referenceDepot;
    private Instant dateEmission;
    private Instant dateValidite;
    /** Date de mise en place effective (passage OUVERT). */
    private Instant dateMiseEnPlace;
    private BigDecimal montantCordon;
    private BigDecimal montantTVAInterieure;
    private BigDecimal soldeCordon;
    private BigDecimal soldeTVA;

    /** Récapitulatif fiscal (tableau d’attribution) — lignes (a) à (g). */
    private BigDecimal valeurDouaneFournitures;
    private BigDecimal droitsEtTaxesDouaneHorsTva;
    /** (c) Taxes de consommation — part du crédit douanier hors TVA, facultative. */
    private BigDecimal taxesConsommation;
    /** (d) accord initial — figé à la saisie. */
    private BigDecimal tvaImportationDouaneAccordee;
    /** Restant de la ligne (d) après liquidations douanières. */
    private BigDecimal tvaImportationDouane;
    private BigDecimal montantMarcheHt;
    private BigDecimal tvaCollecteeTravaux;

    /** Dérivé si (b) et (d) sont renseignés : crédit extérieur e = b + c + d (cohérent avec montantCordon). */
    private BigDecimal creditExterieurRecap;

    /** Dérivé si (g) et (d) sont renseignés : TVA nette intérieure h = g − d (cohérent avec montantTVAInterieure). */
    private BigDecimal creditInterieurNetRecap;

    /** e + h si les deux crédits dérivés sont calculables. */
    private BigDecimal totalCreditImpotRecap;

    private StatutCertificat statut;
    /** Dossier instruit selon le circuit « Trésor » ; {@code false} : ancien circuit (visas). */
    private boolean circuitTresor;
    private Long entrepriseId;
    private String entrepriseRaisonSociale;
    /** NIF du relevé de l'ancienne application (crédit repris) : affiché tant que l'entreprise manque. */
    private String nifArchive;
    /** Entités qui manquent à un crédit repris : ENTREPRISE, AUTORITE, CONVENTION, MARCHE. Vide sinon. */
    private java.util.List<String> entitesManquantes;

    private Long demandeCorrectionId;
    /** Référence lisible de la demande de correction (DC-…), à afficher au lieu de l'identifiant (A12). */
    private String demandeCorrectionReference;

    /**
     * Report de la déclaration portée par la demande de correction d'origine.
     *
     * <p>Dérivé, jamais stocké sur le certificat : la donnée a une seule source. C'est lui qui
     * permet d'avertir, au moment d'ouvrir le crédit, que le dossier comporte des équipements
     * sous régime.
     */
    private Boolean equipementsPresents;
    private Long marcheId;
    /** Numéro, référence et intitulé du marché, pour la liste « Mes crédits » et la fiche (A12, A13). */
    private String marcheNumero;
    private String marcheReference;
    private String marcheIntitule;

    private String autoriteContractanteNom;
    /** Nom du ministère de tutelle de l'autorité contractante (affichage en-tête / PDF). */
    private String autoriteContractanteMinistereTutelleNom;
    /** Code du ministère de tutelle de l'autorité contractante. */
    private String autoriteContractanteMinistereTutelleCode;
}
