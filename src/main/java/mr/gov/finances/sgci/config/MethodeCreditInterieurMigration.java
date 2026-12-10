package mr.gov.finances.sgci.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.LotImportArchiveCredit;
import mr.gov.finances.sgci.domain.entity.TransfertCredit;
import mr.gov.finances.sgci.domain.entity.TvaDeductibleStock;
import mr.gov.finances.sgci.domain.entity.UtilisationTVAInterieure;
import mr.gov.finances.sgci.domain.enums.AuditAction;
import mr.gov.finances.sgci.domain.enums.StatutTransfert;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.LotImportArchiveCreditRepository;
import mr.gov.finances.sgci.repository.TransfertCreditRepository;
import mr.gov.finances.sgci.repository.TvaDeductibleStockRepository;
import mr.gov.finances.sgci.repository.UtilisationCreditRepository;
import mr.gov.finances.sgci.service.AuditService;
import mr.gov.finances.sgci.service.archive.ReleveArchiveParser;
import mr.gov.finances.sgci.service.utilisation.ImputationTvaInterieure;
import mr.gov.finances.sgci.web.dto.archive.ReleveArchiveDto;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Passage à la méthode de calcul de l'ancienne application, validée par la Commission fiscale
 * (décembre 2026) : le crédit intérieur est la TVA nette à payer, chaque TVA intérieure en est
 * retirée telle quelle, et la TVA payée en douane n'est plus mise en réserve pour être déduite.
 *
 * <p>Pour chaque crédit qui portait un stock de TVA déductible ou une TVA intérieure apurée avec
 * déduction, les TVA intérieures déjà débitées sont rejouées dans l'ordre depuis le crédit
 * intérieur initial (plus le reste de TVA d'un transfert exécuté) ; le solde intérieur en sort, et
 * les lignes du stock sont supprimées. Les soldes douaniers ne bougent pas : la TVA de chaque
 * liquidation a déjà été retirée du solde de TVA du cordon.
 *
 * <p>Les relevés déjà analysés des lots d'import d'archive (conservés en JSON) sont rejoués de
 * même, pour que l'écran de reprise affiche le calcul en vigueur et non plus le stock.
 *
 * <p>Idempotente : une fois passée, plus aucun crédit ne porte de stock ni de déduction, et elle
 * ne fait plus rien. Chaque crédit recalculé laisse une trace d'audit avec l'avant et l'après.
 */
@Component
@RequiredArgsConstructor
@Slf4j
@Order(130)
public class MethodeCreditInterieurMigration implements ApplicationRunner {

    private final CertificatCreditRepository certificatRepository;
    private final UtilisationCreditRepository utilisationRepository;
    private final TvaDeductibleStockRepository tvaStockRepository;
    private final TransfertCreditRepository transfertRepository;
    private final AuditService auditService;
    private final LotImportArchiveCreditRepository lotCreditRepository;
    private final ReleveArchiveParser parser;
    private final ObjectMapper objectMapper;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        recalculerCredits();
        rejouerRelevesDesLots();
    }

    private void recalculerCredits() {
        List<TvaDeductibleStock> stock = tvaStockRepository.findAll();
        Set<Long> certificats = new TreeSet<>(utilisationRepository.findCertificatIdsAvecTvaDeductibleUtilisee());
        stock.forEach(s -> certificats.add(s.getCertificatCredit().getId()));
        if (certificats.isEmpty()) {
            return;
        }
        for (Long id : certificats) {
            certificatRepository.findById(id).ifPresent(this::recalculer);
        }
        tvaStockRepository.deleteAll(stock);
        log.info("Méthode de calcul validée : {} crédit(s) recalculé(s), {} ligne(s) de stock de TVA déductible supprimée(s)",
                certificats.size(), stock.size());
    }

    private void rejouerRelevesDesLots() {
        int rejoues = 0;
        for (LotImportArchiveCredit c : lotCreditRepository.findAll()) {
            if (c.getReleveJson() == null || c.getReleveJson().isBlank()) {
                continue;
            }
            try {
                ReleveArchiveDto releve = objectMapper.readValue(c.getReleveJson(), ReleveArchiveDto.class);
                if (!calculeAvecStock(releve)) {
                    continue;
                }
                parser.rejouerTvaInterieure(releve);
                c.setReleveJson(objectMapper.writeValueAsString(releve));
                c.setSoldeInterieurCalcule(releve.getSoldeInterieurCalcule());
                lotCreditRepository.save(c);
                rejoues++;
            } catch (JsonProcessingException | RuntimeException e) {
                log.warn("Relevé du crédit de lot {} non rejoué ({})", c.getId(), e.getMessage());
            }
        }
        if (rejoues > 0) {
            log.info("Méthode de calcul validée : {} relevé(s) de lot d'archive rejoué(s)", rejoues);
        }
    }

    /** Relevé analysé avec l'ancienne règle : stock alimenté, déduction ou report à nouveau. */
    private static boolean calculeAvecStock(ReleveArchiveDto r) {
        if (nonNul(r.getStockTvaEntrees()) || nonNul(r.getStockTvaDeduit()) || nonNul(r.getReportsTotal())
                || (r.getStockTva() != null && !r.getStockTva().isEmpty())) {
            return true;
        }
        return r.getUtilisations() != null && r.getUtilisations().stream()
                .anyMatch(u -> nonNul(u.getTvaDeductibleUtilisee()) || nonNul(u.getReportANouveau()));
    }

    private static boolean nonNul(BigDecimal v) {
        return v != null && v.signum() != 0;
    }

    private void recalculer(CertificatCredit certificat) {
        List<UtilisationTVAInterieure> debitees = new ArrayList<>();
        utilisationRepository.findByCertificatCreditId(certificat.getId()).forEach(u -> {
            if (u instanceof UtilisationTVAInterieure t && (t.getSoldeTVAApres() != null || t.getOrigineArchiveLibelle() != null)) {
                debitees.add(t);
            }
        });
        debitees.sort(Comparator.comparing(MethodeCreditInterieurMigration::dateDebit,
                        Comparator.nullsFirst(Comparator.naturalOrder()))
                .thenComparing(UtilisationTVAInterieure::getId));

        List<TransfertCredit> transferts = new ArrayList<>(transfertRepository.findByCertificatCreditId(certificat.getId())
                .stream().filter(t -> t.getStatut() == StatutTransfert.TRANSFERE && t.getMontant() != null).toList());
        transferts.sort(Comparator.comparing(TransfertCredit::getDateDemande, Comparator.nullsFirst(Comparator.naturalOrder())));

        BigDecimal soldeAvantMigration = nz(certificat.getSoldeTVA());
        BigDecimal solde = nz(certificat.getMontantTVAInterieure());
        int k = 0;
        for (UtilisationTVAInterieure t : debitees) {
            while (k < transferts.size() && avant(transferts.get(k).getDateDemande(), dateDebit(t))) {
                solde = solde.add(transferts.get(k++).getMontant());
            }
            BigDecimal tva = t.getMontantTVA() != null ? t.getMontantTVA() : t.getMontant();
            ImputationTvaInterieure i = ImputationTvaInterieure.imputer(solde, tva);
            t.setMontantTVA(tva);
            t.setTvaDeductibleUtilisee(BigDecimal.ZERO);
            t.setTvaNette(i.tvaNette());
            t.setCreditInterieurUtilise(i.creditUtilise());
            t.setPaiementEntreprise(i.paiementEntreprise());
            t.setReportANouveau(BigDecimal.ZERO);
            t.setSoldeTVAAvant(solde);
            t.setSoldeTVAApres(i.soldeApres());
            solde = i.soldeApres();
        }
        while (k < transferts.size()) {
            solde = solde.add(transferts.get(k++).getMontant());
        }
        utilisationRepository.saveAll(debitees);
        certificat.setSoldeTVA(solde);
        certificatRepository.save(certificat);

        Map<String, Object> trace = new LinkedHashMap<>();
        trace.put("action", "methode_calcul_validee_commission");
        trace.put("soldeInterieurAvant", soldeAvantMigration);
        trace.put("soldeInterieurApres", solde);
        trace.put("tvaInterieuresRejouees", debitees.size());
        auditService.log(AuditAction.UPDATE, "CertificatCredit", String.valueOf(certificat.getId()), trace);
    }

    private static Instant dateDebit(UtilisationTVAInterieure t) {
        return t.getDateLiquidation() != null ? t.getDateLiquidation() : t.getDateDemande();
    }

    /** Un transfert sans date, ou daté au plus tard du jour de l'utilisation, passe avant elle. */
    private static boolean avant(Instant transfert, Instant utilisation) {
        return transfert == null || utilisation == null || !transfert.isAfter(utilisation);
    }

    private static BigDecimal nz(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }
}
