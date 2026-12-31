package mr.gov.finances.sgci.domain.entity;

import jakarta.persistence.*;
import lombok.*;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;
import mr.gov.finances.sgci.domain.enums.TypeUtilisation;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "utilisation_credit")
@Inheritance(strategy = InheritanceType.SINGLE_TABLE)
@DiscriminatorColumn(name = "type_utilisation", discriminatorType = DiscriminatorType.STRING)
@Getter
@Setter
@NoArgsConstructor
public abstract class UtilisationCredit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(name = "type_utilisation", insertable = false, updatable = false)
    private TypeUtilisation type;

    /** Référence lisible standardisée (ex. DU-001-01/2025). */
    @Column(unique = true)
    private String reference;

    /**
     * Référence donnée au dépôt, gardée quand le dossier reçoit le numéro de son crédit
     * ({@code 52/2026}) : les pièces produites avant (reçu de dépôt, lettre d'adoption, certificat à
     * signer) la portent encore. {@code null} tant que la référence n'a pas changé.
     */
    @Column(name = "reference_depot", length = 64)
    private String referenceDepot;

    /**
     * Rang de l'utilisation dans son crédit (le « 3 » de {@code UT 3/52/2026}), donné au dépôt ; pour une
     * utilisation reprise de l'archive, celui du relevé. {@code null} pour un brouillon.
     */
    @Column(name = "rang_credit")
    private Integer rangCredit;

    private Instant dateDemande;

    @Column(precision = 19, scale = 4)
    private BigDecimal montant;

    @Enumerated(EnumType.STRING)
    @Column(name = "statut", nullable = false, length = 32)
    private StatutUtilisation statut = StatutUtilisation.DEMANDEE;

    private Instant dateLiquidation;

    /**
     * Le crédit a été débité : la liquidation (douane) ou l'apurement (TVA intérieure) posent
     * {@code dateLiquidation}. Depuis le 23/11/2026 le débit précède le certificat d'utilisation ;
     * un dossier engagé avant, chez le Président sans débit, termine l'ancien ordre.
     */
    /** Montant imputé sur le crédit avant la première correction du Président ; nul sans correction. */
    @Column(name = "montant_impute_avant_modification", precision = 19, scale = 4)
    private BigDecimal montantImputeAvantModification;

    @Column(name = "motif_modification_president", length = 500)
    private String motifModificationPresident;

    @Column(name = "date_modification_president")
    private Instant dateModificationPresident;

    public boolean creditDebite() {
        return dateLiquidation != null;
    }

    /**
     * {@code TRUE} : dossier instruit selon le circuit « Trésor » (notes du client, décembre 2026).
     * En douane, la DGD valide d'abord le bulletin (48 heures, sinon validation automatique), puis la
     * DGTCP instruit et peut lui demander une correction ; en TVA intérieure, la DGI vise la
     * liquidation avant l'apurement (note de service du 23/12/2026). La DGTCP saisit les quittances, débite le crédit, génère le certificat d'utilisation et transmet
     * le tout au Président, dont la signature rend les pièces visibles à l'entreprise.
     *
     * <p>Posé au dépôt. {@code null} ou {@code FALSE} : dossier déposé avant ce circuit, qui finit
     * selon l'ancien (contrôle DGD, envoi au Trésor, quittance DGI déposée par la DGI).
     */
    @Column(name = "circuit_tresor")
    private Boolean circuitTresor;

    public boolean circuitTresor() {
        return Boolean.TRUE.equals(circuitTresor);
    }

    /** Circuit « Trésor » : motif de la dernière demande de correction adressée par la DGTCP à la Douane. */
    @Column(name = "motif_correction_dgd", length = 1000)
    private String motifCorrectionDgd;

    @Column(name = "date_demande_correction_dgd")
    private Instant dateDemandeCorrectionDgd;

    /**
     * Circuit « Trésor », douane : la Douane valide le bulletin avant la prise en charge par le Trésor
     * (note de service du 23/12/2026, P5). Passé cette échéance, le système valide à sa place.
     */
    @Column(name = "date_limite_validation_dgd")
    private Instant dateLimiteValidationDgd;

    @Column(name = "date_validation_dgd")
    private Instant dateValidationDgd;

    /** Nom de l'agent qui a validé ; {@code null} pour une validation automatique. */
    @Column(name = "validation_dgd_par")
    private String validationDgdPar;

    @Column(name = "validation_dgd_automatique")
    private Boolean validationDgdAutomatique;

    /** Circuit « Trésor », TVA intérieure : visa de la DGI, obligatoire avant la quittance et l'apurement (P6). */
    @Column(name = "date_visa_dgi")
    private Instant dateVisaDgi;

    @Column(name = "visa_dgi_par")
    private String visaDgiPar;

    /** Rejet définitif : motif obligatoire, lu par l'entreprise sur son dossier (recette, R23). */
    @Column(name = "motif_rejet", length = 1000)
    private String motifRejet;

    @Column(name = "date_rejet")
    private Instant dateRejet;

    /**
     * Numéro du certificat d'utilisation ({@code CU-001/2026}), attribué une seule fois par le
     * Président à l'émission. Porté par la classe mère : les deux branches en ont un, la douane
     * comme la TVA intérieure. Héritage SINGLE_TABLE, donc même colonne physique qu'avant.
     */
    @Column(name = "numero_certificat_utilisation", length = 40)
    private String numeroCertificatUtilisation;

    @Column(name = "date_certificat_utilisation")
    private Instant dateCertificatUtilisation;

    /**
     * {@code TRUE} si ce dossier doit passer par l'émission présidentielle avant sa clôture.
     *
     * <p>Posé à {@code TRUE} par le calcul de la DGTCP (liquidation douanière, apurement TVA), donc
     * pour tout dossier instruit depuis l'introduction de l'étape. {@code FALSE} marque les dossiers
     * historiques, arrivés à leur statut final avant que l'application sache émettre un certificat :
     * leur réclamer un acte présidentiel rétroactif serait un faux, et les bloquer à la clôture une
     * régression. Ils sont marqués une seule fois par
     * {@code CertificatUtilisationGrandfatheringMigration}.
     *
     * <p>{@code null} n'a de sens que le temps qui sépare l'ajout de la colonne de ce rattrapage.
     */
    @Column(name = "emission_certificat_requise")
    private Boolean emissionCertificatRequise;

    /**
     * Libellé d'origine de la ligne dans le relevé d'archive, par exemple {@code UT 1 | 1/01/2026}.
     *
     * <p>Sert deux usages : renseigné, il marque une utilisation reprise d'une archive (par
     * opposition à une utilisation saisie dans l'application) ; sa valeur est la clé métier qui
     * évite de réimporter deux fois la même ligne lorsqu'un relevé est reversé complété.
     */
    @Column(name = "origine_archive_libelle", length = 160)
    private String origineArchiveLibelle;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "certificat_credit_id", nullable = false)
    private CertificatCredit certificatCredit;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "entreprise_id")   // vide sur une utilisation reprise d'un crédit encore sans entreprise
    private Entreprise entreprise;
}
