package mr.gov.finances.sgci.domain.entity;

import jakarta.persistence.*;
import lombok.*;
import mr.gov.finances.sgci.domain.enums.MotifCloture;
import mr.gov.finances.sgci.domain.enums.TypeOperationCloture;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "cloture_credit")
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class ClotureCredit {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    /** Référence lisible ({@code CL-NNNN-MM-AAAA}) : c'est elle qu'on affiche, jamais l'id technique. */
    @Column(length = 64)
    private String reference;

    private Instant dateProposition;

    private Instant dateCloture;

    @Enumerated(EnumType.STRING)
    @Column(length = 32)
    private MotifCloture motif;

    /** Précision libre du motif ; obligatoire pour le motif « Autre ». */
    @Column(name = "precision_motif", length = 1000)
    private String precisionMotif;

    @Enumerated(EnumType.STRING)
    private TypeOperationCloture typeOperation;

    @Column(precision = 19, scale = 4)
    private BigDecimal soldeRestant;

    private Boolean approuvee;

    @OneToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "certificat_credit_id")
    private CertificatCredit certificatCredit;
}
