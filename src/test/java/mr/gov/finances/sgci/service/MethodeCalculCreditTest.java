package mr.gov.finances.sgci.service;

import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.service.utilisation.ImputationTvaInterieure;
import mr.gov.finances.sgci.web.exception.ApiException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Méthode de calcul validée par la Commission fiscale (décembre 2026), celle de l'ancienne
 * application : taxes douanières + TVA du cordon = crédit extérieur ; chaque utilisation douanière
 * retire sa TVA et ses taxes de leurs soldes respectifs ; un transfert verse le reste de la TVA du
 * cordon au crédit intérieur ; le crédit intérieur est la TVA nette à payer, dont chaque TVA
 * intérieure est retirée telle quelle.
 */
class MethodeCalculCreditTest {

    @Test
    void laTvaInterieureEstRetireeTelleQuelleDuCreditInterieur() {
        ImputationTvaInterieure i = ImputationTvaInterieure.imputer(new BigDecimal("1000"), new BigDecimal("300"));
        assertThat(i.tvaNette()).isEqualByComparingTo("300");
        assertThat(i.creditUtilise()).isEqualByComparingTo("300");
        assertThat(i.paiementEntreprise()).isEqualByComparingTo("0");
        assertThat(i.soldeApres()).isEqualByComparingTo("700");
    }

    @Test
    void auDelaDuSolde_leCreditEstUtiliseJusquaZero_etLEntreprisePaieLeReste() {
        ImputationTvaInterieure i = ImputationTvaInterieure.imputer(new BigDecimal("100"), new BigDecimal("250"));
        assertThat(i.creditUtilise()).isEqualByComparingTo("100");
        assertThat(i.paiementEntreprise()).isEqualByComparingTo("150");
        assertThat(i.soldeApres()).isEqualByComparingTo("0");
    }

    @Test
    void leTransfertVerseLeResteDeTvaAuCreditInterieur_etLesDroitsSontPerdus() {
        CertificatCredit c = new CertificatCredit();
        c.setSoldeCordon(new BigDecimal("400"));           // droits et taxes hors TVA restants
        c.setTvaImportationDouane(new BigDecimal("900"));  // TVA du cordon restante
        c.setSoldeTVA(new BigDecimal("50"));               // crédit intérieur

        BigDecimal verse = TransfertCreditService.verserResteTvaAuCreditInterieur(c);

        assertThat(verse).isEqualByComparingTo("900");
        assertThat(c.getSoldeTVA()).isEqualByComparingTo("950");
        assertThat(c.getTvaImportationDouane()).isEqualByComparingTo("0");
        assertThat(c.getSoldeCordon()).as("crédit extérieur à zéro").isEqualByComparingTo("0");
    }

    @Test
    void sansResteDeTva_leTransfertEstRefuse() {
        CertificatCredit c = new CertificatCredit();
        c.setSoldeCordon(new BigDecimal("400"));
        c.setTvaImportationDouane(BigDecimal.ZERO);
        c.setSoldeTVA(new BigDecimal("50"));

        assertThatThrownBy(() -> TransfertCreditService.verserResteTvaAuCreditInterieur(c)).isInstanceOf(ApiException.class);
        assertThat(c.getSoldeCordon()).isEqualByComparingTo("400");
        assertThat(c.getSoldeTVA()).isEqualByComparingTo("50");
    }

    /**
     * Parcours complet : intérieur final = intérieur + transfert − Σ TVA intérieures (contrôle de
     * l'ancienne application). La TVA payée en douane n'est jamais déduite d'une TVA intérieure.
     */
    @Test
    void parcoursComplet_interieurFinal_egal_interieur_plus_transfert_moins_tvaInterieures() {
        CertificatCredit c = new CertificatCredit();
        c.setSoldeCordon(new BigDecimal("6000"));          // taxes douanières
        c.setTvaImportationDouane(new BigDecimal("4000")); // TVA déductible du cordon
        c.setSoldeTVA(new BigDecimal("3000"));             // crédit intérieur = TVA nette à payer

        // Utilisation douanière : 1 500 de taxes et 1 000 de TVA, chacune retirée de son solde.
        c.setSoldeCordon(c.getSoldeCordon().subtract(new BigDecimal("1500")));
        c.setTvaImportationDouane(c.getTvaImportationDouane().subtract(new BigDecimal("1000")));

        // Deux TVA intérieures (décompte, achat local) retirées du crédit intérieur.
        c.setSoldeTVA(ImputationTvaInterieure.imputer(c.getSoldeTVA(), new BigDecimal("800")).soldeApres());
        c.setSoldeTVA(ImputationTvaInterieure.imputer(c.getSoldeTVA(), new BigDecimal("700")).soldeApres());
        assertThat(c.getSoldeTVA()).isEqualByComparingTo("1500");

        TransfertCreditService.verserResteTvaAuCreditInterieur(c);

        // 3 000 + 3 000 transférés − (800 + 700)
        assertThat(c.getSoldeTVA()).isEqualByComparingTo("4500");
        assertThat(c.getSoldeCordon()).isEqualByComparingTo("0");
        assertThat(c.getTvaImportationDouane()).isEqualByComparingTo("0");
    }
}
