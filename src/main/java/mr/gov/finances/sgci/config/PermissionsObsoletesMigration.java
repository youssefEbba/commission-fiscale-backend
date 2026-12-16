package mr.gov.finances.sgci.config;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import mr.gov.finances.sgci.domain.entity.Permission;
import mr.gov.finances.sgci.repository.PermissionRepository;
import mr.gov.finances.sgci.repository.RolePermissionRepository;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

/**
 * Supprime les droits qu'aucune route ne contrôle : ils s'affichaient dans l'écran des rôles, on
 * pouvait les accorder ou les retirer, et cela ne changeait rien.
 *
 * <ul>
 *   <li>la gestion des rôles : les rôles sont une énumération, il n'existe ni création ni
 *       désactivation de rôle ; les permissions d'un rôle se règlent par {@code permissions.manage} ;</li>
 *   <li>les rapports de clôture, jamais réalisés ;</li>
 *   <li>trois étapes du transfert que le circuit actuel ne connaît pas ;</li>
 *   <li>l'évaluation par feuille et lettre de correction (calcul DGD, revue et arrêt DGTCP,
 *       arbitrage), retirée : le crédit se met en place depuis la demande de correction visée.</li>
 * </ul>
 *
 * <p>Le seed ne les crée plus ; cette migration les enlève des bases déjà en service, liaisons aux
 * rôles d'abord. Elle ne trouve plus rien à faire dès le deuxième démarrage.
 *
 * <p>{@code @Order(115)} : après {@code DataInitializer} (100) et {@code PermissionsRevoqueesMigration} (110).
 */
@Slf4j
@Component
@RequiredArgsConstructor
@Order(115)
public class PermissionsObsoletesMigration implements ApplicationRunner {

    public static final List<String> CODES_OBSOLETES = List.of(
            "role.create",
            "role.list",
            "role.disable",
            "role.permissions.update",
            "cloture.report.generate",
            "cloture.report.view",
            "transfert.amount.set",
            "transfert.dgtcp.prepare",
            "transfert.dgtcp.verify",
            "correction.dgd.calculate",
            "correction.dgd.evaluate.nomenclature",
            "correction.dgd.evaluate.valeur",
            "correction.president.arbitrate",
            "correction.dgtcp.review",
            "correction.dgtcp.finalize");

    private final PermissionRepository permissionRepository;
    private final RolePermissionRepository rolePermissionRepository;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        int supprimees = 0;
        int liaisons = 0;
        for (String code : CODES_OBSOLETES) {
            Optional<Permission> permission = permissionRepository.findByCode(code);
            if (permission.isEmpty()) {
                continue;
            }
            liaisons += (int) rolePermissionRepository.deleteByPermission(permission.get());
            permissionRepository.delete(permission.get());
            supprimees++;
        }
        if (supprimees > 0) {
            log.info("Migration permissions obsolètes : {} droit(s) supprimé(s), {} liaison(s) rôle/permission retirée(s)",
                    supprimees, liaisons);
        }
    }
}
