package mr.gov.finances.sgci.repository;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import mr.gov.finances.sgci.domain.entity.Entreprise;

import java.util.Optional;

@Repository
public interface EntrepriseRepository extends JpaRepository<Entreprise, Long> {

    Optional<Entreprise> findByNif(String nif);
    boolean existsByNif(String nif);

    /**
     * L'entreprise qui porte ce NIF, quelle que soit la façon de l'écrire : espaces et zéros de tête
     * ne comptent pas (« 0090600034 » et « 90600034 » désignent la même). Un NIF qui n'est pas fait
     * que de chiffres se compare tel quel.
     */
    default Optional<Entreprise> rechercherParNif(String nif) {
        if (nif == null || nif.isBlank()) {
            return Optional.empty();
        }
        Optional<Entreprise> exacte = findByNif(nif.trim());
        String cherche = chiffresDuNif(nif);
        if (exacte.isPresent() || cherche == null) {
            return exacte;
        }
        return findAll().stream().filter(e -> cherche.equals(chiffresDuNif(e.getNif()))).findFirst();
    }

    private static String chiffresDuNif(String nif) {
        String c = nif == null ? "" : nif.replaceAll("[\\s.\\-]", "");
        return c.matches("\\d+") && !c.matches("0+") ? c.replaceFirst("^0+", "") : null;
    }

    Page<Entreprise> findByRaisonSocialeContainingIgnoreCaseOrNifContainingIgnoreCase(String raisonSociale, String nif, Pageable pageable);
}
