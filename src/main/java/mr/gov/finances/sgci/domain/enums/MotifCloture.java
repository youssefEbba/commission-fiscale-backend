package mr.gov.finances.sgci.domain.enums;

/**
 * Motif d'une clôture ou d'une annulation de crédit.
 *
 * <p>Une annulation n'avait que les motifs d'une clôture (« Réception définitive »,
 * « Renonciation ») : une annulation pour erreur, résiliation, fraude ou décision de justice ne
 * pouvait pas être motivée (recette, R40). Chaque motif dit désormais à quelle opération il sert.
 */
public enum MotifCloture {
    // Clôture
    RECEPTION_DEFINITIVE(TypeOperationCloture.CLOTURE),
    SOLDE_ZERO(TypeOperationCloture.CLOTURE),
    EXPIRATION_VALIDITE(TypeOperationCloture.CLOTURE),
    RENONCIATION(null),
    // Annulation
    ERREUR_MATERIELLE(TypeOperationCloture.ANNULATION),
    RESILIATION_MARCHE(TypeOperationCloture.ANNULATION),
    FRAUDE(TypeOperationCloture.ANNULATION),
    DECISION_JUSTICE(TypeOperationCloture.ANNULATION),
    /** Tout autre motif : la précision écrite est alors obligatoire. */
    AUTRE(null);

    /** L'opération que ce motif peut justifier ; {@code null} : les deux. */
    private final TypeOperationCloture operation;

    MotifCloture(TypeOperationCloture operation) {
        this.operation = operation;
    }

    public boolean convientA(TypeOperationCloture type) {
        return operation == null || type == null || operation == type;
    }
}
