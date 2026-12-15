package mr.gov.finances.sgci.service;

import java.security.SecureRandom;

/**
 * Mot de passe provisoire remis à un utilisateur : à la réinitialisation approuvée par
 * l'administrateur, et à la création d'un compte d'agent.
 *
 * <p>Douze caractères tirés d'un alphabet sans caractères ambigus (ni 0/O, ni 1/l/I) : le mot
 * de passe peut être lu à voix haute ou recopié depuis un écran sans erreur.
 */
public final class MotDePasseProvisoire {

    private static final String CARACTERES =
            "ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnpqrstuvwxyz23456789";
    private static final int LONGUEUR = 12;
    private static final SecureRandom ALEA = new SecureRandom();

    private MotDePasseProvisoire() {
    }

    public static String generer() {
        StringBuilder sb = new StringBuilder(LONGUEUR);
        for (int i = 0; i < LONGUEUR; i++) {
            sb.append(CARACTERES.charAt(ALEA.nextInt(CARACTERES.length())));
        }
        return sb.toString();
    }
}
