package mr.gov.finances.sgci.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Élargit en {@code VARCHAR} les colonnes texte qui portent une énumération Java.
 *
 * <p>Une colonne {@code ENUM} fige en base la liste des valeurs connues le jour de sa création.
 * {@code ddl-auto=update} n'y ajoute pas les valeurs apparues depuis : Hibernate compare les
 * <em>types</em>, pas les listes de valeurs. MySQL tronque alors la valeur inconnue et lève
 * « Data truncated for column … », au premier clic de l'utilisateur sur la fonctionnalité neuve —
 * jamais en test, où le schéma est recréé à chaque exécution.
 *
 * <p>La réponse est de ne pas laisser la base arbitrer une liste de valeurs qu'elle ne connaîtra
 * jamais complètement : la colonne devient un {@code VARCHAR} de la longueur déclarée sur l'entité,
 * et la contrainte de valeurs reste là où elle est vraiment exprimée — l'énumération Java et, pour
 * les statuts, le graphe de transitions.
 *
 * <p>Idempotent et sans effet sur une base déjà conforme : une colonne déjà {@code VARCHAR} assez
 * longue n'est pas touchée. S'exécute avant toutes les autres migrations ({@code @Order(50)}) car
 * celles qui écrivent des lignes — {@code UtilisationDouaneViseMigration} et les suivantes —
 * réécrivent la ligne entière, colonne de statut comprise, et échoueraient sur une colonne courte.
 */
@Component
@RequiredArgsConstructor
@Slf4j
@Order(50)
public class ColonnesTexteSchemaMigration implements ApplicationRunner {

    private final JdbcTemplate jdbcTemplate;

    @Override
    public void run(ApplicationArguments args) {
        migrateIfNeeded();
    }

    /**
     * Le registre des colonnes concernées.
     *
     * <p>La longueur est toujours celle déclarée par l'entité sur le champ correspondant — 64 pour
     * {@code Notification.type}, 32 pour {@code UtilisationCredit.statut}. C'est une donnée, et non
     * une suite d'appels, pour que {@code ColonnesTexteSchemaMigrationTest} puisse la relire et
     * vérifier qu'aucune valeur d'énumération n'y dépasse la longueur annoncée.
     */
    static final List<ColonneTexte> REGISTRE = List.of(
            new ColonneTexte("notification", "type", 64, true),
            new ColonneTexte("notification", "entity_type", 64, true),
            new ColonneTexte("utilisation_credit", "statut", 32, true),
            // Ce lot ajoute une valeur à ProcessusDocument : sans cette ligne, le seed des
            // justificatifs de rattachement échouerait sur « Data truncated for column ».
            new ColonneTexte("document_requirement", "processus", 255, true),
            new ColonneTexte("demande_rattachement", "statut", 32, true),
            // Ce lot ajoute TypeMarche : sans cette ligne la colonne resterait un enum MySQL
            // natif, et le quatrième type que la Commission demandera un jour casserait
            // l'enregistrement d'un marché en production, invisible en test.
            new ColonneTexte("marche", "type_marche", 32, false),
            // Sens entrée/sortie des pièces : même raison que les autres. Rendue en enum(…) MySQL
            // natif, la colonne refuserait toute troisième valeur ajoutée plus tard, et l'échec
            // serait invisible en test puisque H2 recrée son schéma.
            new ColonneTexte("document_requirement", "sens", 16, false),
            // Statut de l'avenant (octobre 2026) : texte dès sa création, pour qu'un statut ajouté
            // plus tard ne bute pas sur un ENUM MySQL natif.
            new ColonneTexte("avenant", "statut", 32, false),
            // Indicateurs de référence avant digitalisation (novembre 2026) : texte dès la création.
            new ColonneTexte("valeur_reference_digitalisation", "code", 64, true),
            // Suivi des bénéficiaires (novembre 2026) : catégorie de l'entreprise et du bailleur.
            new ColonneTexte("entreprise", "categorie", 32, false),
            new ColonneTexte("bailleur", "categorie", 32, false),
            // Feedback et satisfaction (novembre 2026).
            new ColonneTexte("retour_utilisateur", "role", 32, true),
            new ColonneTexte("retour_utilisateur", "profil", 32, true),
            new ColonneTexte("retour_utilisateur", "categorie", 32, true),
            new ColonneTexte("enquete_satisfaction", "statut", 32, true),
            new ColonneTexte("question_enquete", "type", 16, true),
            new ColonneTexte("question_enquete", "categorie", 32, false),
            new ColonneTexte("reponse_enquete", "profil", 32, true),
            // Reprise d'archive par fichier de période (novembre 2026).
            new ColonneTexte("lot_import_archive_credit", "statut", 24, true),
            // Historique des connexions (décembre 2026) : LOGIN, LOGIN_ECHEC, LOGOUT. La colonne était
            // un ENUM des cinq premières valeurs, qui aurait refusé les nouvelles (« Data truncated »).
            new ColonneTexte("audit_log", "action", 32, true),
            // Motifs propres à l'annulation (recette du 18/12/2026, R40).
            new ColonneTexte("cloture_credit", "motif", 32, false));

    public void migrateIfNeeded() {
        REGISTRE.forEach(this::widenStringColumnIfNeeded);
    }

    /** Une colonne texte à maintenir à la longueur que son entité déclare. */
    record ColonneTexte(String table, String colonne, int longueur, boolean notNull) {
    }

    /**
     * La sonde et l'instruction émise sont toutes deux propres à MySQL : {@code DATA_TYPE} y vaut
     * {@code varchar}, là où H2 — la base des tests — répond {@code CHARACTER VARYING}. Sur H2 la
     * migration ne fait donc rien, ce qui est sans conséquence : le schéma de test est régénéré
     * depuis les entités à chaque exécution, donc déjà conforme.
     */
    private void widenStringColumnIfNeeded(ColonneTexte c) {
        widenStringColumnIfNeeded(c.table(), c.colonne(), c.longueur(), c.notNull());
    }

    private void widenStringColumnIfNeeded(String table, String column, int minLength, boolean notNull) {
        ColumnInfo info = loadColumnInfo(table, column);
        if (info == null) {
            return;
        }
        if (!info.needsWiden(minLength)) {
            return;
        }
        String nullClause = notNull ? " NOT NULL" : " NULL";
        try {
            jdbcTemplate.execute("ALTER TABLE " + IdentifiantSql.sur(table) + " MODIFY COLUMN " + IdentifiantSql.sur(column)
                    + " VARCHAR(" + minLength + ")" + nullClause);
            log.info("{}: colonne {} migrée vers VARCHAR({})", table, column, minLength);
        } catch (Exception e) {
            log.warn("{}: impossible de migrer la colonne {} — {}", table, column, e.getMessage());
        }
    }

    private ColumnInfo loadColumnInfo(String table, String column) {
        return jdbcTemplate.query("""
                        SELECT DATA_TYPE, CHARACTER_MAXIMUM_LENGTH
                        FROM information_schema.COLUMNS
                        WHERE TABLE_SCHEMA = DATABASE()
                          AND TABLE_NAME = ?
                          AND COLUMN_NAME = ?
                        """,
                rs -> rs.next()
                        ? new ColumnInfo(rs.getString("DATA_TYPE"), rs.getObject("CHARACTER_MAXIMUM_LENGTH", Integer.class))
                        : null,
                table, column);
    }

    record ColumnInfo(String dataType, Integer maxLength) {
        boolean needsWiden(int minLength) {
            if (dataType == null) {
                return false;
            }
            if ("enum".equalsIgnoreCase(dataType)) {
                return true;
            }
            if ("varchar".equalsIgnoreCase(dataType) || "char".equalsIgnoreCase(dataType)) {
                return maxLength == null || maxLength < minLength;
            }
            return false;
        }
    }
}
