package mr.gov.finances.sgci.service.maincourante;

import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.domain.enums.StatutUtilisation;
import mr.gov.finances.sgci.domain.enums.TypeUtilisation;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Quel rôle est attendu sur une utilisation de crédit, selon son statut et son type.
 *
 * <p><b>Cette table n'est pas inventée : elle est dérivée.</b> J'avais d'abord exclu les
 * utilisations de la main courante en affirmant qu'aucune règle enregistrée ne disait qui agit à
 * chaque étape. C'était faux. Deux sources la portent, et leur composition donne exactement ce qui
 * suit :
 *
 * <ul>
 *   <li>{@code UtilisationCreditWorkflow.TRANSITIONS} — depuis un statut, les statuts atteignables.</li>
 *   <li>{@code UtilisationCreditService.assertActorCanTransition} — pour un statut <em>cible</em> et
 *       un type, le rôle autorisé à l'atteindre.</li>
 * </ul>
 *
 * <p>Le rôle attendu sur un dossier est donc celui qui peut le faire avancer d'un cran. Les cibles
 * d'échappement — rejet, mise en incomplet, clôture — sont écartées : elles sont ouvertes presque
 * partout et ne constituent pas « l'étape suivante ».
 *
 * <p><b>Une table dérivée se périme.</b> {@code EtapesUtilisationTest} la confronte aux deux
 * sources : si le circuit change sans que cette table suive, le test rougit. C'est la condition
 * pour qu'une dérivation reste une dérivation et ne devienne pas une copie oubliée.
 */
public final class EtapesUtilisation {

    private EtapesUtilisation() {
    }

    /**
     * Circuit douanier : le dossier passe par la DGD, l'entreprise, la DGTCP puis le Président.
     *
     * <p>Lecture : au statut X, c'est à ce rôle de jouer.
     */
    private static final Map<StatutUtilisation, Set<Role>> DOUANE = new LinkedHashMap<>();

    /** Circuit TVA intérieure : la DGTCP instruit, la DGI encaisse, la DGTCP apure, le Président émet. */
    private static final Map<StatutUtilisation, Set<Role>> TVA_INTERIEURE = new LinkedHashMap<>();

    /**
     * Circuit « Trésor », douane (dossiers déposés depuis décembre 2026) : la DGD valide le bulletin
     * sous 48 heures, la DGTCP instruit et peut lui demander une correction ; l'entreprise saisit le chèque s'il reste
     * une part à payer ; le Président signe.
     */
    private static final Map<StatutUtilisation, Set<Role>> DOUANE_TRESOR = new LinkedHashMap<>();

    /** Circuit « Trésor », TVA intérieure : la DGI vise la liquidation, la DGTCP saisit la quittance DGI. */
    private static final Map<StatutUtilisation, Set<Role>> TVA_INTERIEURE_TRESOR = new LinkedHashMap<>();

    static {
        // ── Douane ─────────────────────────────────────────────────────────────────────────────
        // Le déposant soumet son brouillon, et c'est lui qui répond à une demande de pièce.
        DOUANE.put(StatutUtilisation.BROUILLON, EnumSet.of(Role.ENTREPRISE, Role.SOUS_TRAITANT));
        // INCOMPLETE est volontairement absent : un dossier en attente de pièce figure déjà dans
        // la branche des rejets temporaires de la main courante, et l'inscrire ici afficherait
        // deux fois le même dossier au même déposant.
        // La DGD vérifie, annote le bulletin, puis vise.
        DOUANE.put(StatutUtilisation.DEMANDEE, EnumSet.of(Role.DGD));
        DOUANE.put(StatutUtilisation.A_RECONTROLER, EnumSet.of(Role.DGD));
        DOUANE.put(StatutUtilisation.EN_VERIFICATION, EnumSet.of(Role.DGD));
        // Visé : l'entreprise saisit le chèque. La DGD peut encore ré-annoter, la DGTCP liquider
        // un dossier ancien — les trois sont donc légitimement en attente de quelqu'un.
        DOUANE.put(StatutUtilisation.EN_CONTROLE_DGD, EnumSet.of(Role.DGD, Role.ENTREPRISE));
        DOUANE.put(StatutUtilisation.VISE, EnumSet.of(Role.ENTREPRISE, Role.DGTCP));
        // Chèque saisi : la DGTCP envoie au Trésor, enregistre les quittances, liquide (débit).
        DOUANE.put(StatutUtilisation.CHEQUE_SAISI, EnumSet.of(Role.DGTCP));
        DOUANE.put(StatutUtilisation.ENVOYEE_AU_TRESOR, EnumSet.of(Role.DGTCP));
        DOUANE.put(StatutUtilisation.QUITTANCES_ENREGISTREES, EnumSet.of(Role.DGTCP));
        // Liquidé : la DGTCP transmet au Président, qui corrige éventuellement puis émet.
        DOUANE.put(StatutUtilisation.LIQUIDEE, EnumSet.of(Role.DGTCP));
        DOUANE.put(StatutUtilisation.TRANSMISE_AU_PRESIDENT, EnumSet.of(Role.PRESIDENT));
        // Le certificat émis est la dernière pièce : la DGTCP clôture.
        DOUANE.put(StatutUtilisation.CERTIFICAT_EMIS, EnumSet.of(Role.DGTCP));

        // ── TVA intérieure ─────────────────────────────────────────────────────────────────────
        TVA_INTERIEURE.put(StatutUtilisation.BROUILLON, EnumSet.of(Role.ENTREPRISE, Role.SOUS_TRAITANT));
        // Hors émission du certificat, la DGTCP traite seule cette branche.
        TVA_INTERIEURE.put(StatutUtilisation.DEMANDEE, EnumSet.of(Role.DGTCP));
        TVA_INTERIEURE.put(StatutUtilisation.A_RECONTROLER, EnumSet.of(Role.DGTCP));
        TVA_INTERIEURE.put(StatutUtilisation.EN_VERIFICATION, EnumSet.of(Role.DGTCP));
        // Validée : la DGI délivre la quittance, la DGTCP apure (débit) puis transmet au Président.
        TVA_INTERIEURE.put(StatutUtilisation.VALIDEE, EnumSet.of(Role.DGI));
        TVA_INTERIEURE.put(StatutUtilisation.QUITTANCE_DGI_ENREGISTREE, EnumSet.of(Role.DGTCP));
        TVA_INTERIEURE.put(StatutUtilisation.APUREE, EnumSet.of(Role.DGTCP));
        TVA_INTERIEURE.put(StatutUtilisation.TRANSMISE_AU_PRESIDENT, EnumSet.of(Role.PRESIDENT));
        // Le certificat émis est la dernière pièce : la DGTCP clôture.
        TVA_INTERIEURE.put(StatutUtilisation.CERTIFICAT_EMIS, EnumSet.of(Role.DGTCP));

        // ── Circuit « Trésor », douane ─────────────────────────────────────────────────────────
        DOUANE_TRESOR.put(StatutUtilisation.BROUILLON, EnumSet.of(Role.ENTREPRISE, Role.SOUS_TRAITANT));
        // La Douane valide le bulletin (48 heures, sinon le système) ; après un rejet, il lui revient.
        DOUANE_TRESOR.put(StatutUtilisation.DEMANDEE, EnumSet.of(Role.DGD));
        DOUANE_TRESOR.put(StatutUtilisation.A_RECONTROLER, EnumSet.of(Role.DGD));
        DOUANE_TRESOR.put(StatutUtilisation.EN_VERIFICATION, EnumSet.of(Role.DGTCP));
        // La DGTCP a demandé une correction : la Douane corrige le bulletin et le lui renvoie.
        DOUANE_TRESOR.put(StatutUtilisation.EN_CORRECTION_DGD, EnumSet.of(Role.DGD));
        // Liquidation validée : l'entreprise saisit le chèque s'il reste une part à payer, sinon la
        // DGTCP saisit directement ses quittances.
        DOUANE_TRESOR.put(StatutUtilisation.VISE, EnumSet.of(Role.ENTREPRISE, Role.DGTCP));
        DOUANE_TRESOR.put(StatutUtilisation.CHEQUE_SAISI, EnumSet.of(Role.DGTCP));
        DOUANE_TRESOR.put(StatutUtilisation.QUITTANCES_ENREGISTREES, EnumSet.of(Role.DGTCP));
        DOUANE_TRESOR.put(StatutUtilisation.LIQUIDEE, EnumSet.of(Role.DGTCP));
        DOUANE_TRESOR.put(StatutUtilisation.TRANSMISE_AU_PRESIDENT, EnumSet.of(Role.PRESIDENT));
        DOUANE_TRESOR.put(StatutUtilisation.CERTIFICAT_EMIS, EnumSet.of(Role.DGTCP));

        // ── Circuit « Trésor », TVA intérieure ─────────────────────────────────────────────────
        TVA_INTERIEURE_TRESOR.put(StatutUtilisation.BROUILLON, EnumSet.of(Role.ENTREPRISE, Role.SOUS_TRAITANT));
        TVA_INTERIEURE_TRESOR.put(StatutUtilisation.DEMANDEE, EnumSet.of(Role.DGTCP));
        TVA_INTERIEURE_TRESOR.put(StatutUtilisation.A_RECONTROLER, EnumSet.of(Role.DGTCP));
        TVA_INTERIEURE_TRESOR.put(StatutUtilisation.EN_VERIFICATION, EnumSet.of(Role.DGTCP));
        // Validée : la DGI vise la liquidation, puis la DGTCP saisit la quittance DGI.
        TVA_INTERIEURE_TRESOR.put(StatutUtilisation.VALIDEE, EnumSet.of(Role.DGI));
        TVA_INTERIEURE_TRESOR.put(StatutUtilisation.VISE, EnumSet.of(Role.DGTCP));
        TVA_INTERIEURE_TRESOR.put(StatutUtilisation.QUITTANCE_DGI_ENREGISTREE, EnumSet.of(Role.DGTCP));
        TVA_INTERIEURE_TRESOR.put(StatutUtilisation.APUREE, EnumSet.of(Role.DGTCP));
        TVA_INTERIEURE_TRESOR.put(StatutUtilisation.TRANSMISE_AU_PRESIDENT, EnumSet.of(Role.PRESIDENT));
        TVA_INTERIEURE_TRESOR.put(StatutUtilisation.CERTIFICAT_EMIS, EnumSet.of(Role.DGTCP));
    }

    private static Map<StatutUtilisation, Set<Role>> table(TypeUtilisation type, boolean circuitTresor) {
        if (type == TypeUtilisation.TVA_INTERIEURE) {
            return circuitTresor ? TVA_INTERIEURE_TRESOR : TVA_INTERIEURE;
        }
        return circuitTresor ? DOUANE_TRESOR : DOUANE;
    }

    /** Les statuts qui attendent ce rôle, pour ce type d'utilisation, dans l'ancien circuit. */
    public static Set<StatutUtilisation> statutsAttendantLeRole(TypeUtilisation type, Role role) {
        return statutsAttendantLeRole(type, role, false);
    }

    /** Les statuts qui attendent ce rôle, pour ce type d'utilisation et ce circuit. */
    public static Set<StatutUtilisation> statutsAttendantLeRole(TypeUtilisation type, Role role, boolean circuitTresor) {
        Set<StatutUtilisation> out = EnumSet.noneOf(StatutUtilisation.class);
        table(type, circuitTresor).forEach((statut, roles) -> {
            if (roles.contains(role)) {
                out.add(statut);
            }
        });
        return out;
    }

    /** Vrai si ce rôle intervient quelque part dans l'un des circuits, ancien ou « Trésor ». */
    public static boolean intervientDansLeCircuit(Role role) {
        for (TypeUtilisation type : TypeUtilisation.values()) {
            if (!statutsAttendantLeRole(type, role, false).isEmpty()
                    || !statutsAttendantLeRole(type, role, true).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /** Le libellé du geste attendu dans l'ancien circuit, pour la colonne « action » de la main courante. */
    public static String action(TypeUtilisation type, StatutUtilisation statut) {
        return action(type, statut, false);
    }

    /** Le libellé du geste attendu, selon le circuit du dossier. */
    public static String action(TypeUtilisation type, StatutUtilisation statut, boolean circuitTresor) {
        if (circuitTresor) {
            String libelle = actionCircuitTresor(type, statut);
            if (libelle != null) {
                return libelle;
            }
        }
        if (statut == StatutUtilisation.BROUILLON) {
            return "Soumettre la demande d'utilisation";
        }
        if (statut == StatutUtilisation.INCOMPLETE) {
            return "Compléter le dossier et le re-soumettre";
        }
        if (type == TypeUtilisation.TVA_INTERIEURE) {
            return switch (statut) {
                case DEMANDEE, A_RECONTROLER, EN_VERIFICATION -> "Vérifier et valider l'utilisation";
                case VALIDEE -> "Enregistrer la quittance DGI";
                case QUITTANCE_DGI_ENREGISTREE -> "Apurer la TVA intérieure";
                case APUREE -> "Transmettre au Président";
                case TRANSMISE_AU_PRESIDENT -> "Vérifier les montants et émettre le certificat d'utilisation";
                case CERTIFICAT_EMIS -> "Clôturer l'utilisation";
                default -> "Traiter l'utilisation";
            };
        }
        return switch (statut) {
            case DEMANDEE, A_RECONTROLER, EN_VERIFICATION -> "Vérifier le bulletin de liquidation";
            case EN_CONTROLE_DGD -> "Viser le bulletin, ou saisir le chèque";
            case VISE -> "Saisir le chèque de la part à payer";
            case CHEQUE_SAISI -> "Envoyer au Trésor";
            case ENVOYEE_AU_TRESOR -> "Enregistrer les quittances du Trésor";
            case QUITTANCES_ENREGISTREES -> "Liquider l'utilisation";
            case LIQUIDEE -> "Transmettre au Président";
            case TRANSMISE_AU_PRESIDENT -> "Vérifier les montants et émettre le certificat d'utilisation";
            case CERTIFICAT_EMIS -> "Clôturer l'utilisation";
            default -> "Traiter l'utilisation";
        };
    }

    /** Les gestes propres au circuit « Trésor » ; {@code null} quand le libellé commun convient. */
    private static String actionCircuitTresor(TypeUtilisation type, StatutUtilisation statut) {
        if (type == TypeUtilisation.TVA_INTERIEURE) {
            return switch (statut) {
                case VALIDEE -> "Viser la liquidation de TVA";
                case VISE -> "Saisir la quittance DGI";
                case APUREE -> "Générer le certificat d'utilisation et transmettre au Président";
                case TRANSMISE_AU_PRESIDENT -> "Signer le certificat d'utilisation";
                default -> null;
            };
        }
        return switch (statut) {
            case DEMANDEE, A_RECONTROLER -> "Vérifier et valider le bulletin de liquidation (48 heures)";
            case EN_VERIFICATION ->
                    "Vérifier le bulletin, demander une correction à la Douane ou valider la liquidation";
            case EN_CORRECTION_DGD -> "Corriger le bulletin et le renvoyer au Trésor";
            case VISE -> "Saisir le chèque de la part à payer, ou les quittances du Trésor";
            case CHEQUE_SAISI -> "Enregistrer les quittances du Trésor";
            case LIQUIDEE -> "Générer le certificat d'utilisation et transmettre au Président";
            case TRANSMISE_AU_PRESIDENT -> "Signer le certificat d'utilisation";
            default -> null;
        };
    }
}
