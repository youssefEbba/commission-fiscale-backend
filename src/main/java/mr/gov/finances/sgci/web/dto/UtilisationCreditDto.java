package mr.gov.finances.sgci.web.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;
import mr.gov.finances.sgci.domain.enums.TypeAchat;
import mr.gov.finances.sgci.domain.enums.TypeUtilisation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UtilisationCreditDto {

    private Long id;
    /** Référence lisible standardisée (ex. DU-01/2025). */
    private String reference;
    /** Référence du dépôt, remplacée par le numéro du crédit (ex. {@code CR-0003-12-2026} devenue {@code 52/2026}). */
    private String referenceDepot;
    /** Rang de l'utilisation dans son crédit (le « 3 » de {@code UT 3/52/2026}) ; {@code null} pour un brouillon. */
    private Integer rangCredit;
    private TypeUtilisation type;
    private Instant dateDemande;
    private BigDecimal montant;
    private StatutUtilisation statut;
    private Instant dateLiquidation;
    private Long certificatCreditId;
    /** Numéro technique du crédit rattaché, pour l'affichage en liste et en détail. */
    private String certificatNumero;
    /** Référence lisible du crédit ({@code CR-001-01/2026}), à préférer au numéro quand elle existe. */
    private String certificatReference;
    private Long entrepriseId;

    /** Entreprise titulaire du certificat (bénéficiaire du crédit), distincte du demandeur si sous-traitance. */
    private Long certificatTitulaireEntrepriseId;
    private String certificatTitulaireRaisonSociale;

    /**
     * {@code true} lorsque la demande est portée par l’entreprise sous-traitante (entreprise demandeuse
     * ≠ titulaire du certificat).
     */
    private Boolean demandeurEstSousTraitant;

    /** Champs spécifiques utilisation douanière */
    /** Montant imputé avant la correction du Président (à mentionner sur le certificat) ; nul sans correction. */
    private BigDecimal montantImputeAvantModification;
    private String motifModificationPresident;
    private Instant dateModificationPresident;
    /** Le crédit a été débité (liquidation ou apurement) : le certificat porte alors les montants définitifs. */
    private boolean creditDebite;
    /** Dossier instruit selon le circuit « Trésor » ; {@code false} : ancien circuit (contrôle DGD). */
    private boolean circuitTresor;
    /** Circuit « Trésor » : motif et date de la dernière demande de correction adressée à la Douane. */
    private String motifCorrectionDgd;
    private Instant dateDemandeCorrectionDgd;
    /** Circuit « Trésor », douane : échéance de la Douane pour valider le bulletin, puis sa validation. */
    private Instant dateLimiteValidationDgd;
    private Instant dateValidationDgd;
    private String validationDgdPar;
    /** {@code true} : validé par le système, la Douane ne s'étant pas prononcée dans le délai. */
    private Boolean validationDgdAutomatique;
    /** Circuit « Trésor », TVA intérieure : visa de la DGI sur la liquidation. */
    private Instant dateVisaDgi;
    private String visaDgiPar;
    /** Rejet définitif : motif et date, affichés sur le dossier. */
    private String motifRejet;
    private Instant dateRejet;

    /** Libellé de l'opération dans le relevé de l'ancienne application, pour une utilisation reprise de l'archive. */
    private String origineArchiveLibelle;

    /** Le premier numéro de déclaration ; tous sont dans {@link #numerosDeclaration}. */
    private String numeroDeclaration;
    private java.util.List<String> numerosDeclaration;
    private String numeroBulletin;
    private Instant dateDeclaration;
    private Boolean enregistreeSYDONIA;
    private BigDecimal soldeCordonAvant;
    private BigDecimal soldeCordonApres;

    /** Lignes du bulletin saisies par l'entreprise, annotées par le DGD. */
    private List<LigneBulletinDto> lignes;

    /** Chèque certifié fourni par l'entreprise (après visa DGD). */
    private String banqueNom;
    private String numeroCheque;
    private BigDecimal montantCheque;
    private Instant dateCheque;

    /** Quittances Trésor enregistrées par le DGTCP. */
    private List<QuittanceTresorDto> quittances;

    /** Total pris en charge par le CI (somme des lignes AU_CI). Renseigné après liquidation. */
    private BigDecimal totalPrisEnCharge;

    /** Total à payer comptant (somme des lignes A_PAYER). Renseigné après liquidation. */
    private BigDecimal totalAPayer;

    /** Part TVA des lignes AU_CI – pour info comptable. Renseigné après liquidation. */
    private BigDecimal montantTVADouane;

    /** Part hors-TVA des lignes AU_CI – pour info comptable. Renseigné après liquidation. */
    private BigDecimal montantDroits;

    /** Champs spécifiques utilisation TVA intérieure */
    private TypeAchat typeAchat;
    /** Le premier numéro de facture ; tous sont dans {@link #numerosFacture}. */
    private String numeroFacture;
    private java.util.List<String> numerosFacture;
    private Instant dateFacture;
    private BigDecimal montantTVAInterieure;
    private String numeroDecompte;

    private BigDecimal tvaDeductibleUtilisee;
    private BigDecimal tvaNette;
    private BigDecimal creditInterieurUtilise;
    private BigDecimal paiementEntreprise;
    private BigDecimal reportANouveau;
    private BigDecimal soldeTVAAvant;
    private BigDecimal soldeTVAApres;

    /** Quittance DGI déposée avant l'apurement. {@code null} tant qu'elle n'a pas été fournie. */
    private QuittanceDgiDto quittanceDgi;

    /** Numéro du certificat d'utilisation, attribué à son émission par le Président ({@code CU-001/2026}). */
    private String numeroCertificatUtilisation;
    /**
     * Vrai pour une utilisation reprise de l'archive papier : son certificat n'a pas été numérisé,
     * et l'écran doit le dire au lieu d'afficher « Pas encore émis » (anomalie A20).
     */
    private boolean repriseArchive;
    private Instant dateCertificatUtilisation;

    /**
     * Vrai si l'appelant peut voir le certificat d'utilisation : toujours pour les directions ; pour
     * le déposant, à partir de l'envoi au Trésor en douane, et de l'enregistrement de la quittance DGI
     * en TVA intérieure.
     *
     * <p>Tant qu'il est faux, le numéro et la date ci-dessus sont retirés de la réponse. Le front s'y
     * fie pour afficher la carte du certificat et son téléchargement, sans recalculer la règle.
     */
    private Boolean certificatUtilisationCommunicable;

    /** Raison sociale de l'entreprise demanderesse, pour l'édition du certificat d'utilisation. */
    private String entrepriseNom;
}
