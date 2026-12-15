package mr.gov.finances.sgci.web.controller;

import lombok.RequiredArgsConstructor;
import mr.gov.finances.sgci.domain.enums.AuditAction;
import mr.gov.finances.sgci.service.AuditLogQueryService;
import mr.gov.finances.sgci.service.AuditService;
import mr.gov.finances.sgci.web.exception.ApiErrorCode;
import mr.gov.finances.sgci.web.exception.ApiException;
import mr.gov.finances.sgci.web.dto.AuditLogDto;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;

@RestController
@RequestMapping("/api/audit-logs")
@RequiredArgsConstructor
public class AuditLogController {

    private final AuditLogQueryService queryService;

    /**
     * Liste paginée des transactions (qui, quand, quoi, objet).
     * Filtres optionnels : username, entityType, action, dateFrom, dateTo.
     */
    @GetMapping
    @PreAuthorize("hasAuthority('security.audit.view')")
    public ResponseEntity<org.springframework.data.domain.Page<AuditLogDto>> getAll(
            @RequestParam(required = false) String username,
            @RequestParam(required = false) String entityType,
            @RequestParam(required = false) AuditAction action,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant dateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant dateTo,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        org.springframework.data.domain.Pageable pageable = org.springframework.data.domain.PageRequest.of(page, size);
        return ResponseEntity.ok(queryService.findWithFilters(username, entityType, action, dateFrom, dateTo, pageable));
    }

    /** Actions de l'historique des connexions. */
    private static final Set<AuditAction> ACTIONS_CONNEXION =
            EnumSet.of(AuditAction.LOGIN, AuditAction.LOGIN_ECHEC, AuditAction.LOGOUT);

    /**
     * Historique des connexions : réussites, échecs (avec leur motif) et déconnexions, les plus
     * récentes d'abord. Droit distinct du journal d'activité : {@code security.logins.view}.
     */
    @GetMapping("/connexions")
    @PreAuthorize("hasAuthority('security.logins.view')")
    public ResponseEntity<org.springframework.data.domain.Page<AuditLogDto>> getConnexions(
            @RequestParam(required = false) String username,
            @RequestParam(required = false) AuditAction action,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant dateFrom,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant dateTo,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size
    ) {
        if (action != null && !ACTIONS_CONNEXION.contains(action)) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Action " + action + " : l'historique des connexions ne connaît que LOGIN, LOGIN_ECHEC et LOGOUT");
        }
        String identifiant = username == null || username.isBlank() ? null : username.trim();
        org.springframework.data.domain.Pageable pageable =
                org.springframework.data.domain.PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 200));
        return ResponseEntity.ok(queryService.findWithFilters(identifiant, AuditService.TYPE_CONNEXION, action,
                dateFrom, dateTo, pageable));
    }
}
