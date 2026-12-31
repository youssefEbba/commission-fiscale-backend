package mr.gov.finances.sgci.config;

import jakarta.persistence.Column;
import jakarta.persistence.Enumerated;
import mr.gov.finances.sgci.config.ColonnesTexteSchemaMigration.ColonneTexte;
import mr.gov.finances.sgci.config.ColonnesTexteSchemaMigration.ColumnInfo;
import mr.gov.finances.sgci.domain.entity.DemandeRattachement;
import mr.gov.finances.sgci.domain.entity.DocumentRequirement;
import mr.gov.finances.sgci.domain.entity.HistoriqueStatut;
import mr.gov.finances.sgci.domain.entity.Marche;
import mr.gov.finances.sgci.domain.entity.Notification;
import mr.gov.finances.sgci.domain.entity.UtilisationCredit;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Une colonne texte doit pouvoir accueillir toutes les valeurs de son énumération.
 *
 * <p>C'est le seul garde-fou possible contre « Data truncated for column … » : les tests tournent
 * sur H2, schéma recréé à chaque exécution, et ne verront jamais la colonne MySQL réelle. Ce que
 * l'on peut verrouiller ici, c'est que la longueur inscrite au registre soit celle que l'entité
 * déclare, et qu'aucune valeur d'énumération ne la dépasse — le jour où quelqu'un ajoute un statut
 * de quarante caractères, le build rougit au lieu de la production.
 *
 * <p>Nommé {@code *Test} et sans Spring : il doit s'exécuter à chaque build, pas seulement sur
 * demande comme les {@code *IT} de ce projet.
 */
class ColonnesTexteSchemaMigrationTest {

    /** Où vit, dans le modèle, la colonne inscrite au registre. */
    private static final Map<String, FieldRef> ORIGINE = Map.ofEntries(
            Map.entry("notification.type", new FieldRef(Notification.class, "type")),
            Map.entry("notification.entity_type", new FieldRef(Notification.class, "entityType")),
            Map.entry("utilisation_credit.statut", new FieldRef(UtilisationCredit.class, "statut")),
            Map.entry("document_requirement.processus", new FieldRef(DocumentRequirement.class, "processus")),
            Map.entry("demande_rattachement.statut", new FieldRef(DemandeRattachement.class, "statut")),
            Map.entry("marche.type_marche", new FieldRef(Marche.class, "typeMarche")),
            Map.entry("document_requirement.sens", new FieldRef(DocumentRequirement.class, "sens")),
            Map.entry("avenant.statut", new FieldRef(mr.gov.finances.sgci.domain.entity.Avenant.class, "statut")),
            Map.entry("valeur_reference_digitalisation.code", new FieldRef(
                    mr.gov.finances.sgci.domain.entity.ValeurReferenceDigitalisation.class, "code")),
            Map.entry("entreprise.categorie", new FieldRef(mr.gov.finances.sgci.domain.entity.Entreprise.class, "categorie")),
            Map.entry("bailleur.categorie", new FieldRef(mr.gov.finances.sgci.domain.entity.Bailleur.class, "categorie")),
            Map.entry("retour_utilisateur.role", new FieldRef(mr.gov.finances.sgci.domain.entity.RetourUtilisateur.class, "role")),
            Map.entry("retour_utilisateur.profil", new FieldRef(mr.gov.finances.sgci.domain.entity.RetourUtilisateur.class, "profil")),
            Map.entry("retour_utilisateur.categorie", new FieldRef(mr.gov.finances.sgci.domain.entity.RetourUtilisateur.class, "categorie")),
            Map.entry("enquete_satisfaction.statut", new FieldRef(mr.gov.finances.sgci.domain.entity.EnqueteSatisfaction.class, "statut")),
            Map.entry("question_enquete.type", new FieldRef(mr.gov.finances.sgci.domain.entity.QuestionEnquete.class, "type")),
            Map.entry("question_enquete.categorie", new FieldRef(mr.gov.finances.sgci.domain.entity.QuestionEnquete.class, "categorie")),
            Map.entry("reponse_enquete.profil", new FieldRef(mr.gov.finances.sgci.domain.entity.ReponseEnquete.class, "profil")),
            Map.entry("lot_import_archive_credit.statut", new FieldRef(mr.gov.finances.sgci.domain.entity.LotImportArchiveCredit.class, "statut")),
            Map.entry("audit_log.action", new FieldRef(mr.gov.finances.sgci.domain.entity.AuditLog.class, "action")),
            Map.entry("cloture_credit.motif", new FieldRef(mr.gov.finances.sgci.domain.entity.ClotureCredit.class, "motif")));

    private record FieldRef(Class<?> entite, String champ) {
    }

    // ── la cohérence du registre ───────────────────────────────────────────────────────────────

    @Test
    void chaqueColonneDuRegistreEstRattacheeAUnChamp() {
        // Sans cette assertion, on peut ajouter une ligne au registre sans que rien ne vérifie
        // qu'elle tient ses promesses.
        for (ColonneTexte c : ColonnesTexteSchemaMigration.REGISTRE) {
            assertThat(ORIGINE)
                    .as("Colonne %s.%s inscrite au registre mais non rattachée à un champ d'entité",
                            c.table(), c.colonne())
                    .containsKey(c.table() + "." + c.colonne());
        }
    }

    @Test
    void laLongueurDuRegistreEstCelleDeclareeParLentite() throws Exception {
        for (ColonneTexte c : ColonnesTexteSchemaMigration.REGISTRE) {
            FieldRef ref = ORIGINE.get(c.table() + "." + c.colonne());
            Field field = ref.entite().getDeclaredField(ref.champ());
            Column column = field.getAnnotation(Column.class);

            assertThat(column)
                    .as("%s#%s n'est pas annoté @Column", ref.entite().getSimpleName(), ref.champ())
                    .isNotNull();
            assertThat(column.length())
                    .as("Le registre élargit %s.%s à %d alors que l'entité en déclare %d : la base "
                            + "et le modèle divergeraient", c.table(), c.colonne(), c.longueur(),
                            column.length())
                    .isEqualTo(c.longueur());
        }
    }

    @Test
    void aucuneValeurDenumerationNeDepasseLaLongueurDeSaColonne() throws Exception {
        for (ColonneTexte c : ColonnesTexteSchemaMigration.REGISTRE) {
            FieldRef ref = ORIGINE.get(c.table() + "." + c.colonne());
            Field field = ref.entite().getDeclaredField(ref.champ());
            if (!field.getType().isEnum()) {
                continue;
            }
            for (Object valeur : field.getType().getEnumConstants()) {
                String nom = ((Enum<?>) valeur).name();
                assertThat(nom.length())
                        .as("La valeur %s.%s fait %d caractères, la colonne %s.%s n'en accepte que %d",
                                field.getType().getSimpleName(), nom, nom.length(),
                                c.table(), c.colonne(), c.longueur())
                        .isLessThanOrEqualTo(c.longueur());
            }
        }
    }

    @Test
    void laColonneDuBugEstBienInscrite() {
        // Le défaut rapporté en recette : TRANSMISE_AU_PRESIDENT refusé par un ENUM antérieur.
        assertThat(ColonnesTexteSchemaMigration.REGISTRE)
                .extracting(ColonneTexte::table, ColonneTexte::colonne)
                .contains(org.assertj.core.groups.Tuple.tuple("utilisation_credit", "statut"));
    }

    // ── la décision d'élargir ──────────────────────────────────────────────────────────────────

    @Test
    void unEnumEstToujoursElargi() {
        // Quelle que soit sa liste de valeurs : on ne sait pas la comparer, et une colonne ENUM
        // ne gagnera jamais de valeur par ddl-auto.
        assertThat(new ColumnInfo("enum", null).needsWiden(32)).isTrue();
        assertThat(new ColumnInfo("ENUM", 25).needsWiden(32)).isTrue();
    }

    @Test
    void unVarcharTropCourtEstElargi() {
        assertThat(new ColumnInfo("varchar", 20).needsWiden(32)).isTrue();
        assertThat(new ColumnInfo("char", 10).needsWiden(32)).isTrue();
        assertThat(new ColumnInfo("varchar", null).needsWiden(32)).isTrue();
    }

    @Test
    void unVarcharDejaConformeNestPasTouche() {
        // L'idempotence tient à cette ligne : sans elle, un ALTER serait émis à chaque démarrage.
        assertThat(new ColumnInfo("varchar", 32).needsWiden(32)).isFalse();
        assertThat(new ColumnInfo("varchar", 64).needsWiden(32)).isFalse();
    }

    @Test
    void unTypeNonTextuelEstLaisseIntact() {
        for (String type : List.of("bigint", "datetime", "decimal", "text", "tinyint")) {
            assertThat(new ColumnInfo(type, null).needsWiden(32))
                    .as("type %s", type).isFalse();
        }
        assertThat(new ColumnInfo(null, null).needsWiden(32)).isFalse();
    }
    // ── l'historisation des statuts ────────────────────────────────────────────────────────────

    @Test
    void historiqueStatutNeDeclareAucuneColonneEnumeree() {
        // Ses deux colonnes de statut accueillent les valeurs de huit énumérations différentes
        // — demande, certificat, utilisation, transfert, convention, marché, sous-traitance,
        // référentiel projet — qu'aucun type Java ne couvre. Un @Enumerated serait rendu par
        // Hibernate en colonne MySQL enum(...) native, qu'un redémarrage n'élargit jamais : ajouter
        // un statut casserait l'écriture en production sans qu'aucun test ne le voie, puisque H2
        // recrée son schéma à chaque exécution. C'est ici, et nulle part ailleurs, que ça se garde.
        for (Field champ : HistoriqueStatut.class.getDeclaredFields()) {
            assertThat(champ.getAnnotation(Enumerated.class))
                    .as("le champ %s ne doit pas être @Enumerated", champ.getName())
                    .isNull();
        }
    }

    @Test
    void historiqueStatutAccueilleLePlusLongDesStatuts() {
        // QUITTANCE_DGI_ENREGISTREE, 25 caractères, est le plus long du modèle aujourd'hui.
        // Si quelqu'un en ajoute un plus long que la colonne, ce test le dit avant la production.
        int longueurDeclaree = longueurDuChamp("statutApres");
        int plusLong = java.util.stream.Stream.of(
                        mr.gov.finances.sgci.domain.enums.StatutDemande.values(),
                        mr.gov.finances.sgci.domain.enums.StatutCertificat.values(),
                        mr.gov.finances.sgci.domain.enums.StatutUtilisation.values(),
                        mr.gov.finances.sgci.domain.enums.StatutTransfert.values(),
                        mr.gov.finances.sgci.domain.enums.StatutConvention.values(),
                        mr.gov.finances.sgci.domain.enums.StatutMarche.values(),
                        mr.gov.finances.sgci.domain.enums.StatutSousTraitance.values(),
                        mr.gov.finances.sgci.domain.enums.StatutReferentielProjet.values())
                .flatMap(java.util.Arrays::stream)
                .mapToInt(v -> v.name().length())
                .max()
                .orElseThrow();

        assertThat(longueurDeclaree)
                .as("statut_apres doit accueillir le plus long statut du modèle (%d caractères)", plusLong)
                .isGreaterThanOrEqualTo(plusLong);
        assertThat(longueurDuChamp("statutAvant")).isGreaterThanOrEqualTo(plusLong);
    }

    private static int longueurDuChamp(String nom) {
        try {
            Field champ = HistoriqueStatut.class.getDeclaredField(nom);
            Column colonne = champ.getAnnotation(Column.class);
            assertThat(colonne).as("le champ %s doit déclarer une longueur", nom).isNotNull();
            return colonne.length();
        } catch (NoSuchFieldException e) {
            throw new AssertionError("champ " + nom + " absent de HistoriqueStatut", e);
        }
    }
}
