package mr.gov.finances.sgci.web.controller;

import mr.gov.finances.sgci.web.exception.ApiErrorCode;
import mr.gov.finances.sgci.web.exception.ApiException;

import lombok.RequiredArgsConstructor;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.service.NotificationService;
import mr.gov.finances.sgci.web.dto.NotificationDto;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/notifications")
@RequiredArgsConstructor
public class NotificationController {

    private final NotificationService service;

    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public List<NotificationDto> getAll(@AuthenticationPrincipal AuthenticatedUser user) {
        if (user == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        return service.findByUser(user.getUserId());
    }

    @GetMapping("/unread-count")
    @PreAuthorize("isAuthenticated()")
    public long getUnreadCount(@AuthenticationPrincipal AuthenticatedUser user) {
        if (user == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        return service.countUnread(user.getUserId());
    }

    @PatchMapping("/{id}/read")
    @ResponseStatus(HttpStatus.OK)
    @PreAuthorize("isAuthenticated()")
    public NotificationDto markAsRead(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser user) {
        if (user == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        return service.markAsRead(id, user.getUserId());
    }

    @PatchMapping("/read-all")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("isAuthenticated()")
    public void markAllAsRead(@AuthenticationPrincipal AuthenticatedUser user) {
        if (user == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        service.markAllAsRead(user.getUserId());
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("isAuthenticated()")
    public void supprimer(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser user) {
        if (user == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        service.supprimer(id, user.getUserId());
    }

    /** {@code DELETE /api/notifications?lues=true} : vide les notifications déjà lues. */
    @DeleteMapping
    @PreAuthorize("isAuthenticated()")
    public java.util.Map<String, Long> supprimerLues(@RequestParam(defaultValue = "false") boolean lues,
                                                     @AuthenticationPrincipal AuthenticatedUser user) {
        if (user == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        if (!lues) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Seules les notifications lues se suppriment en masse : précisez lues=true");
        }
        return java.util.Map.of("supprimees", service.supprimerLues(user.getUserId()));
    }
}
