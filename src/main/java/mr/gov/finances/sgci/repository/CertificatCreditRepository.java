package mr.gov.finances.sgci.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface CertificatCreditRepository extends JpaRepository<CertificatCredit, Long> {

    Optional<CertificatCredit> findByNumero(String numero);
    Optional<CertificatCredit> findByReference(String reference);
    Optional<CertificatCredit> findFirstByReferenceIgnoreCase(String reference);
    /** Crédit retrouvé par la référence de son dépôt, remplacée depuis par le numéro du crédit. */
    Optional<CertificatCredit> findFirstByReferenceDepotIgnoreCase(String referenceDepot);
    boolean existsByReference(String reference);

    /** Références et numéros qui se terminent par l'année donnée (« /2026 »), pour la numérotation des crédits. */
    @Query("select c.reference from CertificatCredit c where c.reference like :suffixe")
    List<String> referencesFinissantPar(@Param("suffixe") String suffixe);

    @Query("select c.numero from CertificatCredit c where c.numero like :suffixe")
    List<String> numerosFinissantPar(@Param("suffixe") String suffixe);
    boolean existsByNumero(String numero);

    /** Crédits repris de l'ancienne application (« ARCHIVE- »). */
    List<CertificatCredit> findByNumeroStartingWith(String prefixe);

    /** Crédits repris encore sans entreprise, avec le NIF de leur relevé. */
    List<CertificatCredit> findByEntrepriseIsNullAndNifArchiveIsNotNull();
    boolean existsByDemandeCorrectionId(Long demandeCorrectionId);
    Optional<CertificatCredit> findFirstByDemandeCorrectionId(Long demandeCorrectionId);

    /** Certificats non annulés pour cette demande (unicité mise en place). */
    long countByDemandeCorrectionIdAndStatutNot(Long demandeCorrectionId, StatutCertificat statut);

    /** Crédits d'une demande qui ne sont pas dans l'un des statuts donnés (clôture du marché). */
    long countByDemandeCorrectionIdAndStatutNotIn(Long demandeCorrectionId, java.util.Collection<StatutCertificat> statuts);

    /** Autres certificats non annulés pour la même demande (exclut le certificat en cours d’édition / soumission). */
    long countByDemandeCorrectionIdAndStatutNotAndIdNot(Long demandeCorrectionId, StatutCertificat statut, Long excludeCertificatId);
    List<CertificatCredit> findByStatutOrderByDateEmissionDescIdDesc(StatutCertificat statut);

    List<CertificatCredit> findByStatutInOrderByDateEmissionDescIdDesc(Collection<StatutCertificat> statuts);

    List<CertificatCredit> findByEntrepriseIdOrderByDateEmissionDescIdDesc(Long entrepriseId);

    /** Un crédit, ouvert ou en cours de mise en place, né d'une demande de ce marché. */
    @Query("select count(c) > 0 from CertificatCredit c where c.demandeCorrection.marche.id = :marcheId and c.statut <> mr.gov.finances.sgci.domain.enums.StatutCertificat.ANNULE")
    boolean existsCreditActifSurMarche(@org.springframework.data.repository.query.Param("marcheId") Long marcheId);

    List<CertificatCredit> findAllByOrderByDateEmissionDescIdDesc();

    Optional<CertificatCredit> findFirstByEntrepriseIdAndStatutOrderByIdDesc(Long entrepriseId, StatutCertificat statut);

    @Query("select distinct c from CertificatCredit c join c.demandeCorrection dc where dc.autoriteContractante.id = :autoriteContractanteId order by c.dateEmission desc, c.id desc")
    List<CertificatCredit> findAllByAutoriteContractanteId(@Param("autoriteContractanteId") Long autoriteContractanteId);

    @Query("select distinct c from CertificatCredit c join c.demandeCorrection dc join dc.marche m join m.delegues md where md.delegue.id = :delegueId order by c.dateEmission desc, c.id desc")
    List<CertificatCredit> findAllByDelegueId(@Param("delegueId") Long delegueId);

    @Query("select count(c) > 0 from CertificatCredit c join c.demandeCorrection dc join dc.marche m join m.delegues md where md.delegue.id = :delegueId and c.id = :certificatId")
    boolean existsAccessByDelegue(@Param("delegueId") Long delegueId, @Param("certificatId") Long certificatId);
}
