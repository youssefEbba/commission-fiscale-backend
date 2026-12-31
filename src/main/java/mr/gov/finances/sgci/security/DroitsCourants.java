package mr.gov.finances.sgci.security;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Les droits de la requête en cours, lus là où une route accepte plusieurs droits.
 *
 * <p>Une route ouverte à « valider OU rejeter » laisse passer quiconque détient l'un des deux ; le
 * geste demandé doit alors être rapproché du droit qui le permet. Sans ce contrôle, retirer
 * « valider » à un rôle depuis l'écran des rôles ne l'empêchait pas de valider (recette du
 * 18 décembre, R43).
 *
 * <p>Les droits sont relus en base à chaque requête par {@link JwtAuthenticationFilter} : un droit
 * retiré prend effet tout de suite, sans attendre la fin de la session.
 */
public final class DroitsCourants {

    private DroitsCourants() {
    }

    public static boolean possede(String permission) {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || auth.getAuthorities() == null) {
            return false;
        }
        for (GrantedAuthority a : auth.getAuthorities()) {
            if (permission.equals(a.getAuthority())) {
                return true;
            }
        }
        return false;
    }
}
