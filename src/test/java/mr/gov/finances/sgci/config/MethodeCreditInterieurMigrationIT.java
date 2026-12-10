package mr.gov.finances.sgci.config;

import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.TvaDeductibleStock;
import mr.gov.finances.sgci.domain.entity.UtilisationTVAInterieure;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;
import mr.gov.finances.sgci.domain.enums.TvaDeductibleStockSource;
import mr.gov.finances.sgci.domain.enums.TypeUtilisation;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.TvaDeductibleStockRepository;
import mr.gov.finances.sgci.repository.UtilisationCreditRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Les crédits calculés avec le stock de TVA déductible sont recalculés selon la méthode validée
 * par la Commission : TVA intérieures retirées telles quelles du crédit intérieur initial.
 */
@SpringBootTest
@ActiveProfiles("test")
class MethodeCreditInterieurMigrationIT {

    @Autowired private MethodeCreditInterieurMigration migration;
    @Autowired private CertificatCreditRepository certificatRepository;
    @Autowired private UtilisationCreditRepository utilisationRepository;
    @Autowired private TvaDeductibleStockRepository stockRepository;

    @Test
    @Transactional
    void leSoldeInterieurEstRejoueSansDeduction_etLeStockSupprime() {
        CertificatCredit cert = certificatRepository.findByNumero("CI-DEMO-SCEN-E").orElseThrow();
        cert.setMontantTVAInterieure(new BigDecimal("1000"));
        cert.setSoldeTVA(new BigDecimal("1400"));   // gonflé par 400 de TVA douane déduite
        certificatRepository.saveAndFlush(cert);
        Instant t0 = Instant.now().minus(10, ChronoUnit.DAYS);
        UtilisationTVAInterieure premiere = tva(cert, "300", "400", "1000", "1000", t0);           // net −100 reporté
        UtilisationTVAInterieure seconde = tva(cert, "700", "0", "1100", "400", t0.plus(1, ChronoUnit.DAYS));
        stockRepository.save(TvaDeductibleStock.builder().certificatCredit(cert)
                .source(TvaDeductibleStockSource.UTILISATION_DOUANE)
                .montantInitial(new BigDecimal("400")).montantRestant(BigDecimal.ZERO).dateCreation(t0).build());

        migration.run(null);

        UtilisationTVAInterieure p = (UtilisationTVAInterieure) utilisationRepository.findById(premiere.getId()).orElseThrow();
        UtilisationTVAInterieure s = (UtilisationTVAInterieure) utilisationRepository.findById(seconde.getId()).orElseThrow();
        assertThat(p.getTvaDeductibleUtilisee()).isEqualByComparingTo("0");
        assertThat(p.getSoldeTVAAvant()).isEqualByComparingTo("1000");
        assertThat(p.getSoldeTVAApres()).isEqualByComparingTo("700");
        assertThat(p.getReportANouveau()).isEqualByComparingTo("0");
        // 700 sur un solde de 700 : tout le solde est utilisé.
        assertThat(s.getSoldeTVAAvant()).isEqualByComparingTo("700");
        assertThat(s.getSoldeTVAApres()).isEqualByComparingTo("0");
        assertThat(certificatRepository.findById(cert.getId()).orElseThrow().getSoldeTVA()).isEqualByComparingTo("0");
        assertThat(stockRepository.findByCertificatCreditIdOrderByDateCreationAsc(cert.getId())).isEmpty();

        // Deuxième passage : plus rien à faire.
        certificatRepository.findById(cert.getId()).orElseThrow().setSoldeTVA(new BigDecimal("5"));
        migration.run(null);
        assertThat(certificatRepository.findById(cert.getId()).orElseThrow().getSoldeTVA()).isEqualByComparingTo("5");
    }

    private UtilisationTVAInterieure tva(CertificatCredit cert, String montant, String deduction,
                                         String avant, String apres, Instant date) {
        UtilisationTVAInterieure u = new UtilisationTVAInterieure();
        u.setType(TypeUtilisation.TVA_INTERIEURE);
        u.setStatut(StatutUtilisation.APUREE);
        u.setDateDemande(date);
        u.setDateLiquidation(date);
        u.setMontant(new BigDecimal(montant));
        u.setMontantTVA(new BigDecimal(montant));
        u.setTvaDeductibleUtilisee(new BigDecimal(deduction));
        u.setSoldeTVAAvant(new BigDecimal(avant));
        u.setSoldeTVAApres(new BigDecimal(apres));
        u.setNumeroFacture("FAC-MIG-" + System.nanoTime());
        u.setDateFacture(date);
        u.setCertificatCredit(cert);
        u.setEntreprise(cert.getEntreprise());
        return (UtilisationTVAInterieure) utilisationRepository.save(u);
    }
}
