package mr.gov.finances.sgci.domain.enums;

public enum AuditAction {
    CREATE,
    UPDATE,
    DELETE,
    LEGACY_INJECT,
    /** Correction manuelle par un administrateur système (document ou information), motif obligatoire. */
    ADMIN_CORRECTION,
    /** Connexion réussie (type d'entité {@code Connexion}). */
    LOGIN,
    /** Connexion refusée : identifiants faux, compte inactif ou trop de tentatives (motif renseigné). */
    LOGIN_ECHEC,
    /** Déconnexion volontaire : toutes les sessions du compte sont fermées. */
    LOGOUT
}
