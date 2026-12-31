package mr.gov.finances.sgci.config;

import java.util.List;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Rend facultatives les colonnes qu'un crédit repris de l'ancienne application peut laisser vides :
 * l'entreprise, l'autorité contractante et la convention se rattachent après la reprise.
 *
 * <p>{@code ddl-auto=update} n'enlève jamais un NOT NULL : sans cette migration, la reprise d'un crédit
 * sans entreprise échouerait en production et réussirait en test. Sans effet si la colonne est déjà
 * facultative.
 */
@Component
@RequiredArgsConstructor
@Slf4j
@Order(45)
public class ColonnesFacultativesSchemaMigration implements ApplicationRunner {

    record Colonne(String table, String nom) {
    }

    static final List<Colonne> COLONNES = List.of(
            new Colonne("certificat_credit", "entreprise_id"),
            new Colonne("utilisation_credit", "entreprise_id"),
            new Colonne("demande_correction", "entreprise_id"),
            new Colonne("demande_correction", "autorite_contractante_id"),
            new Colonne("demande_correction", "convention_id"),
            new Colonne("dossier_ged", "entreprise_id"));

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void run(ApplicationArguments args) {
        COLONNES.forEach(this::rendreFacultative);
    }

    private void rendreFacultative(Colonne c) {
        // COLUMN_TYPE n'existe que sur MySQL/MariaDB ; ailleurs (H2 des tests), le schéma vient des entités.
        String type;
        try {
            type = jdbcTemplate.query("""
                            SELECT COLUMN_TYPE FROM information_schema.COLUMNS
                            WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = ? AND COLUMN_NAME = ?
                              AND IS_NULLABLE = 'NO'
                            """,
                    rs -> rs.next() ? rs.getString(1) : null, c.table(), c.nom());
        } catch (org.springframework.dao.DataAccessException e) {
            log.debug("{}.{} : contrôle ignoré sur cette base ({})", c.table(), c.nom(), e.getMessage());
            return;
        }
        if (type == null) {
            return;
        }
        if (!type.toLowerCase().startsWith("bigint")) {
            log.error("{}.{} : type inattendu « {} », colonne laissée obligatoire", c.table(), c.nom(), type);
            return;
        }
        try {
            jdbcTemplate.execute("ALTER TABLE " + IdentifiantSql.sur(c.table()) + " MODIFY COLUMN "
                    + IdentifiantSql.sur(c.nom()) + " BIGINT NULL");
            log.info("{}.{} : colonne rendue facultative (crédits repris à rattacher)", c.table(), c.nom());
        } catch (org.springframework.dao.DataAccessException e) {
            log.error("{}.{} : impossible de rendre la colonne facultative — la reprise d'un crédit sans "
                    + "rattachement échouera", c.table(), c.nom(), e);
        }
    }
}
