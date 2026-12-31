package mr.gov.finances.sgci.web.support;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Limitation de débit par adresse IP sur la vérification publique.
 *
 * <p>L'endpoint est ouvert sans authentification et les numéros de documents sont séquentiels : un
 * balayage les énumérerait en quelques minutes. La réponse ne contient aucune donnée financière,
 * donc l'enjeu est modeste — mais rien ne justifie de laisser moissonner la liste des bénéficiaires.
 *
 * <p>Fenêtre glissante grossière, en mémoire, sans dépendance : le projet n'embarque pas de
 * limiteur, et en ajouter un pour ce seul besoin serait disproportionné. Conséquence assumée : la
 * limite est <b>par instance</b> et ne survit pas à un redémarrage. Derrière plusieurs instances ou
 * un répartiteur de charge, elle doit être reprise au niveau de la passerelle.
 */
@Component
public class VerificationPubliqueRateLimiter {

    private static final int MAX_PAR_FENETRE = 30;
    private static final Duration FENETRE = Duration.ofMinutes(1);
    /** Au-delà, on purge : borne la mémoire face à une distribution d'adresses. */
    private static final int MAX_ENTREES = 10_000;

    private final Map<String, Compteur> compteurs = new ConcurrentHashMap<>();

    private record Compteur(Instant debut, AtomicInteger appels) {}

    /**
     * Adresse de l'appelant, en tenant compte des proxys.
     *
     * <p>nginx <b>ajoute</b> l'adresse qu'il voit à la fin de {@code X-Forwarded-For} : le début de la
     * liste est ce que le client a bien voulu écrire. On lit donc la liste depuis la fin et on retient
     * la première adresse publique, en sautant nos propres relais (adresses privées). Prendre la
     * première valeur laissait contourner toute limite en changeant d'en-tête à chaque appel. Quand
     * tout est privé (accès depuis le réseau du ministère), la première adresse distingue les postes.
     *
     * <p>Posé ici, et non dans un contrôleur, parce que toutes les routes publiques doivent lire
     * cette adresse de la même façon : une seconde copie finirait par en diverger.
     */
    public static String adresseAppelante(jakarta.servlet.http.HttpServletRequest request) {
        String transmise = request.getHeader("X-Forwarded-For");
        if (transmise != null && !transmise.isBlank()) {
            String[] adresses = transmise.split(",");
            for (int i = adresses.length - 1; i >= 0; i--) {
                String adresse = adresses[i].trim();
                if (!adresse.isEmpty() && !estPrivee(adresse)) {
                    return adresse;
                }
            }
            return adresses.length > 0 ? adresses[0].trim() : request.getRemoteAddr();
        }
        return request.getRemoteAddr();
    }

    private static boolean estPrivee(String a) {
        String ip = a.toLowerCase(java.util.Locale.ROOT).replaceFirst("^::ffff:", "");
        return ip.startsWith("10.") || ip.startsWith("192.168.") || ip.startsWith("127.") || ip.equals("::1")
                || ip.matches("172\\.(1[6-9]|2\\d|3[01])\\..*") || ip.startsWith("fc") || ip.startsWith("fd");
    }

    /** {@code true} si l'appel est accepté, {@code false} s'il dépasse le quota. */

    public boolean autorise(String ip) {
        return autorise(ip, "verification", MAX_PAR_FENETRE);
    }

    /**
     * Refuse l'appel (429) au-delà de {@code max} par minute pour cette famille de routes. Chaque
     * famille a son compteur : consulter la liste des entités n'empêche pas de déposer sa demande.
     */
    public void exiger(jakarta.servlet.http.HttpServletRequest request, String famille, int max) {
        if (!autorise(adresseAppelante(request), famille, max)) {
            throw new mr.gov.finances.sgci.web.exception.ApiException(429,
                    mr.gov.finances.sgci.web.exception.ApiErrorCode.TROP_DE_REQUETES,
                    "Trop de requêtes depuis cette adresse. Réessayez dans une minute.");
        }
    }

    boolean autorise(String ip, String famille, int max) {
        if (ip == null || ip.isBlank()) {
            return true;
        }
        String identite = famille + '|' + (ip.length() > 64 ? ip.substring(0, 64) : ip);
        Instant maintenant = Instant.now();
        if (compteurs.size() > MAX_ENTREES) {
            compteurs.entrySet().removeIf(e -> estExpire(e.getValue(), maintenant));
        }
        Compteur compteur = compteurs.compute(identite, (cle, actuel) ->
                (actuel == null || estExpire(actuel, maintenant))
                        ? new Compteur(maintenant, new AtomicInteger())
                        : actuel);
        return compteur.appels().incrementAndGet() <= max;
    }

    private static boolean estExpire(Compteur c, Instant maintenant) {
        return c.debut().plus(FENETRE).isBefore(maintenant);
    }
}
