package mr.gov.finances.sgci.domain.entity;

import jakarta.persistence.*;
import lombok.*;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

@Entity
@Table(name = "certificat_credit")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class CertificatCredit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(unique = true)
    private String numero;

    /** Référence lisible standardisée (ex. CR-001-01/2025). Distincte de {@link #numero} (code-barres / unicité). */
    @Column(unique = true)
    private String reference;

    /**
     * Référence donnée au dépôt, gardée quand le dossier reçoit le numéro de son crédit
     * ({@code 52/2026}) : les pièces produites avant (reçu de dépôt, lettre d'adoption, certificat à
     * signer) la portent encore. {@code null} tant que la référence n'a pas changé.
     */
    @Column(name = "reference_depot", length = 64)
    private String referenceDepot;

    private Instant dateEmission;

    /**
     * Filet de sécurité : la date d'émission ne doit jamais être vide, quel que soit le chemin de
     * création (formulaire, reprise d'archive, script). Les appelants qui connaissent la date réelle
     * la renseignent ; les autres héritent de l'horodatage d'insertion.
     */
    @PrePersist
    void horodaterEmissionSiAbsente() {
        if (dateEmission == null) {
            dateEmission = Instant.now();
        }
    }
    private Instant dateValidite;

    /** Date de mise en place effective (passage au statut {@code OUVERT}). Utilisée par le journal des crédits. */
    private Instant dateMiseEnPlace;

    /**
     * Enveloppe « crédit cordon / extérieur » (récap. fiscal : ligne e = b + c + d, imputations douane).
     *
     * <p>La ventilation est exigée exacte avant l'ouverture du crédit : droits et taxes de douane
     * hors TVA (b), taxes de consommation (c) et TVA à l'import (d) doivent en restituer le total.
     */
    @Column(precision = 19, scale = 4)
    private BigDecimal montantCordon;

    /**
     * Enveloppe « crédit TVA intérieure » (récap. fiscal : ligne h = g − d, décomptes / achats locaux).
     */
    @Column(precision = 19, scale = 4)
    private BigDecimal montantTVAInterieure;

    @Column(precision = 19, scale = 4)
    private BigDecimal soldeCordon;

    @Column(precision = 19, scale = 4)
    private BigDecimal soldeTVA;

    /** Récap. : (a) valeur en douane des fournitures importées. */
    @Column(precision = 19, scale = 4)
    private BigDecimal valeurDouaneFournitures;

    /** Récap. : (b) droits et taxes douaniers (hors ventilation TVA import). */
    @Column(precision = 19, scale = 4)
    private BigDecimal droitsEtTaxesDouaneHorsTva;

    /**
     * Récap. : (c) taxes de consommation. Ligne distincte des droits (b) et de la TVA (d), mais
     * comme (b) elle relève du crédit douanier hors TVA : le crédit extérieur vaut b + c + d et le
     * solde cordon consommable vaut b + c.
     */
    @Column(precision = 19, scale = 4)
    private BigDecimal taxesConsommation;

    /**
     * Récap. : (d) TVA à l’import — montant **accordé initialement** (figé à la saisie DGTCP / création).
     * Sert aux contrôles de cohérence avec (b), (g) et aux champs dérivés en lecture.
     */
    @Column(precision = 19, scale = 4)
    private BigDecimal tvaImportationDouaneAccordee;

    /**
     * Restant de la ligne (d) après chaque liquidation douanière : la TVA d’importation réelle imputée
     * est retranchée de ce solde lors de la liquidation douanière (endpoint dédié côté service utilisations).
     * À l’ouverture / après saisie des montants, égal à {@link #tvaImportationDouaneAccordee}.
     */
    @Column(precision = 19, scale = 4)
    private BigDecimal tvaImportationDouane;

    /** Récap. : (f) montant du marché / offre HT (travaux). */
    @Column(precision = 19, scale = 4)
    private BigDecimal montantMarcheHt;

    /** Récap. : (g) TVA collectée sur travaux (ex. 16 % × f). */
    @Column(precision = 19, scale = 4)
    private BigDecimal tvaCollecteeTravaux;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false)
    @Builder.Default
    private StatutCertificat statut = StatutCertificat.EN_CONTROLE;

    /**
     * {@code TRUE} : dossier instruit selon le circuit « Trésor » (notes du client, décembre 2026).
     * La DGTCP instruit seule, ouvre le crédit et génère le certificat, puis le transmet au
     * Président, qui signe ; la DGI et la DGD ne visent plus, elles sont notifiées.
     *
     * <p>Posé au dépôt. {@code null} ou {@code FALSE} : dossier déposé avant ce circuit, qui finit
     * selon l'ancien (visas DGI, DGD et DGTCP).
     */
    @Column(name = "circuit_tresor")
    private Boolean circuitTresor;

    public boolean circuitTresor() {
        return Boolean.TRUE.equals(circuitTresor);
    }

    /**
     * Titulaire du crédit. Vide seulement pour un crédit repris de l'ancienne application dont le NIF
     * n'est pas encore celui d'une entreprise enregistrée : le crédit se consulte, mais aucune
     * utilisation ne s'y dépose avant le rattachement ({@code RattachementArchiveService}).
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "entreprise_id")
    private Entreprise entreprise;

    /** NIF lu dans le relevé de l'ancienne application : il rattache l'entreprise quand elle s'inscrit. */
    @Column(name = "nif_archive", length = 32)
    private String nifArchive;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "lettre_correction_id")
    private LettreCorrection lettreCorrection;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "demande_correction_id")
    private DemandeCorrection demandeCorrection;

    @OneToMany(mappedBy = "certificatCredit", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<Item> items = new ArrayList<>();

    @OneToMany(mappedBy = "certificatCredit", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<UtilisationCredit> utilisations = new ArrayList<>();

    @OneToMany(mappedBy = "certificatCredit", cascade = CascadeType.ALL, orphanRemoval = true)
    @Builder.Default
    private List<Avenant> avenants = new ArrayList<>();

    @OneToOne(mappedBy = "certificatCredit", cascade = CascadeType.ALL, orphanRemoval = true)
    private TransfertCredit transfertCredit;

    @OneToOne(mappedBy = "certificatCredit", cascade = CascadeType.ALL, orphanRemoval = true)
    private SousTraitance sousTraitance;

    @OneToOne(mappedBy = "certificatCredit", cascade = CascadeType.ALL, orphanRemoval = true)
    private ClotureCredit clotureCredit;
}
