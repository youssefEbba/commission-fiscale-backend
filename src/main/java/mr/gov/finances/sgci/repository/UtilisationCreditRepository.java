package mr.gov.finances.sgci.repository;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import mr.gov.finances.sgci.domain.entity.UtilisationCredit;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;

import java.util.Collection;
import java.util.List;

@Repository
public interface UtilisationCreditRepository extends JpaRepository<UtilisationCredit, Long> {

    /** Plus grand rang déjà donné dans un crédit ({@code UT n/…}). */
    @Query("select max(u.rangCredit) from UtilisationCredit u where u.certificatCredit.id = :certificatId")
    Integer maxRangCredit(@org.springframework.data.repository.query.Param("certificatId") Long certificatId);

    boolean existsByReference(String reference);

    /** Circuit « Trésor », douane : les dossiers dont le bulletin attend la Douane au-delà de son échéance. */
    @Query("select u.id from UtilisationDouaniere u where u.circuitTresor = true and u.statut in :attente "
            + "and u.dateLimiteValidationDgd <= :maintenant order by u.id")
    List<Long> findIdsBulletinsEchus(@Param("attente") Collection<StatutUtilisation> attente,
                                     @Param("maintenant") java.time.Instant maintenant);

    /** Les mêmes, déposés avant que la règle existe : aucune échéance n'est enregistrée. */
    @Query("select u from UtilisationDouaniere u where u.circuitTresor = true and u.statut in :attente "
            + "and u.dateLimiteValidationDgd is null order by u.id")
    List<mr.gov.finances.sgci.domain.entity.UtilisationDouaniere> findBulletinsSansEcheance(
            @Param("attente") Collection<StatutUtilisation> attente);

    /** Résolution d'un certificat d'utilisation par son numéro ({@code CU-007/2026}). */
    java.util.Optional<UtilisationCredit> findByNumeroCertificatUtilisation(String numeroCertificatUtilisation);

    List<UtilisationCredit> findByCertificatCreditId(Long certificatCreditId);

    /** Utilisations reprises de l'archive de l'ancienne application. */
    List<UtilisationCredit> findByOrigineArchiveLibelleIsNotNull();

    /** Crédits dont une TVA intérieure a été apurée avec une TVA déductible (méthode abandonnée). */
    @Query("select distinct u.certificatCredit.id from UtilisationTVAInterieure u where u.tvaDeductibleUtilisee > 0")
    List<Long> findCertificatIdsAvecTvaDeductibleUtilisee();

    long countByCertificatCreditIdAndStatutNotIn(Long certificatCreditId, Collection<StatutUtilisation> statuts);

    List<UtilisationCredit> findByEntrepriseId(Long entrepriseId);

    /** Toutes les utilisations sur les certificats dont l’entreprise titulaire est {@code entrepriseId}. */
    List<UtilisationCredit> findByCertificatCredit_Entreprise_Id(Long entrepriseId);

    @Query("select u from UtilisationCredit u join u.certificatCredit c join c.demandeCorrection dc "
            + "where dc.autoriteContractante.id = :autoriteContractanteId")
    List<UtilisationCredit> findAllByAutoriteContractanteId(@Param("autoriteContractanteId") Long autoriteContractanteId);

    @Query("select u from UtilisationCredit u join u.certificatCredit c join c.demandeCorrection dc join dc.marche m join m.delegues md "
            + "where md.delegue.id = :delegueId")
    List<UtilisationCredit> findAllByDelegueId(@Param("delegueId") Long delegueId);
}
