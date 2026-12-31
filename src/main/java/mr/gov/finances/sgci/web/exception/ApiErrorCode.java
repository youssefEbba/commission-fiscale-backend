package mr.gov.finances.sgci.web.exception;

/**
 * Codes d’erreur stables exposés dans {@link ErrorResponse#code()} (contrat API).
 * Le front peut faire un switch sur ces constantes ; le libellé reste dans {@code message}.
 */
public final class ApiErrorCode {

    private ApiErrorCode() {
    }

    public static final String VALIDATION_FAILED = "VALIDATION_FAILED";
    public static final String RESOURCE_NOT_FOUND = "RESOURCE_NOT_FOUND";
    public static final String ACCESS_DENIED = "ACCESS_DENIED";
    public static final String ROLE_FORBIDDEN = "ROLE_FORBIDDEN";
    public static final String CONFLICT = "CONFLICT";
    /** L'entreprise choisie pour un crédit repris n'a pas le NIF du crédit : à confirmer. */
    public static final String NIF_DIFFERENT = "NIF_DIFFERENT";
    public static final String BUSINESS_RULE_VIOLATION = "BUSINESS_RULE_VIOLATION";
    public static final String WORKFLOW_TRANSITION_INVALID = "WORKFLOW_TRANSITION_INVALID";
    public static final String AUTH_REQUIRED = "AUTH_REQUIRED";
    public static final String INVALID_CREDENTIALS = "INVALID_CREDENTIALS";
    public static final String FILE_TOO_LARGE = "FILE_TOO_LARGE";
    public static final String INTERNAL_ERROR = "INTERNAL_ERROR";
    /** Route appelée avec une méthode HTTP qu'elle n'accepte pas (HTTP 405). */
    public static final String METHOD_NOT_ALLOWED = "METHOD_NOT_ALLOWED";
    public static final String STORAGE_UPLOAD_FAILED = "STORAGE_UPLOAD_FAILED";
    /** MinIO / S3 indisponible ou mal configuré (HTTP 503). */
    public static final String OBJECT_STORAGE_UNAVAILABLE = "OBJECT_STORAGE_UNAVAILABLE";
    /** API de change (open.er-api, exchangerate.host, etc.) injoignable ou en erreur (HTTP 503). */
    public static final String EXTERNAL_EXCHANGE_SERVICE_UNAVAILABLE = "EXTERNAL_EXCHANGE_SERVICE_UNAVAILABLE";
    /** Service « Vérifier NIF » de la DGI injoignable ou en erreur (HTTP 503). */
    public static final String DGI_SERVICE_UNAVAILABLE = "DGI_SERVICE_UNAVAILABLE";
    /** Fonctionnalité désactivée par configuration (HTTP 503). */
    public static final String FEATURE_DISABLED = "FEATURE_DISABLED";

    /** Marché déjà lié à une demande de correction non annulée. */
    public static final String MARCHE_DEMANDE_ACTIVE = "MARCHE_DEMANDE_ACTIVE";

    /** Modification interdite (workflow déjà engagé ou statut incompatible). */
    public static final String DEMANDE_NON_EDITABLE = "DEMANDE_NON_EDITABLE";
    /** Statut courant incompatible avec l'action demandée. */
    public static final String STATUT_INCOMPATIBLE = "STATUT_INCOMPATIBLE";
    /** Un visa attendu avant celui-ci n'a pas encore été posé (circuit séquentiel P7). */
    public static final String VISA_PREALABLE_MANQUANT = "VISA_PREALABLE_MANQUANT";
    /** Solde douanier insuffisant pour exécuter le transfert demandé. */
    public static final String SOLDE_INSUFFISANT = "SOLDE_INSUFFISANT";
    /** Numéro de décompte ou de facture déjà utilisé sur ce crédit. */
    public static final String JUSTIFICATIF_DEJA_UTILISE = "JUSTIFICATIF_DEJA_UTILISE";
    /** Apurement TVA demandé sans quittance DGI préalable. */
    public static final String QUITTANCE_DGI_MANQUANTE = "QUITTANCE_DGI_MANQUANTE";
    /** Quota d'appels dépassé sur un endpoint ouvert (vérification publique). */
    public static final String TROP_DE_REQUETES = "TROP_DE_REQUETES";
    /** Clôture demandée alors que le Président n'a pas encore émis le certificat d'utilisation. */
    public static final String CERTIFICAT_UTILISATION_NON_EMIS = "CERTIFICAT_UTILISATION_NON_EMIS";
}
