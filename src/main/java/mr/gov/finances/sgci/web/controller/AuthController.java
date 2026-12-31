package mr.gov.finances.sgci.web.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.service.AuthService;
import mr.gov.finances.sgci.service.PasswordResetService;
import mr.gov.finances.sgci.service.PermissionService;
import mr.gov.finances.sgci.web.dto.CheckEmailRequest;
import mr.gov.finances.sgci.web.dto.CheckEmailResponse;
import mr.gov.finances.sgci.web.dto.LoginRequest;
import mr.gov.finances.sgci.web.dto.LoginResponse;
import mr.gov.finances.sgci.web.dto.PasswordResetRequestBody;
import mr.gov.finances.sgci.web.dto.PasswordResetRequestResponse;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class AuthController {

    private final AuthService authService;
    private final PasswordResetService passwordResetService;
    private final PermissionService permissionService;
    private final mr.gov.finances.sgci.web.support.VerificationPubliqueRateLimiter rateLimiter;

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request,
                                               jakarta.servlet.http.HttpServletRequest requete) {
        // Large : tout un service peut sortir par la même adresse. Le compte, lui, se bloque après 5 échecs.
        rateLimiter.exiger(requete, "connexion", 60);
        return ResponseEntity.ok(authService.login(request));
    }

    /** Déconnexion réelle : le jeton présenté, et tous ceux du même compte, sont refusés ensuite. */
    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@AuthenticationPrincipal AuthenticatedUser user) {
        authService.deconnecter(user != null ? user.getUserId() : null);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/password-reset/check-email")
    public CheckEmailResponse checkEmailForPasswordReset(@Valid @RequestBody CheckEmailRequest request,
                                                         jakarta.servlet.http.HttpServletRequest requete) {
        rateLimiter.exiger(requete, "mot-de-passe", 20);
        return passwordResetService.checkEmail(request.getEmail());
    }

    @PostMapping("/password-reset/request")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public PasswordResetRequestResponse requestPasswordReset(@Valid @RequestBody PasswordResetRequestBody request,
                                                              jakarta.servlet.http.HttpServletRequest requete) {
        rateLimiter.exiger(requete, "mot-de-passe", 20);
        return passwordResetService.submitRequest(request.getEmail());
    }

    @GetMapping("/me")
    public ResponseEntity<Map<String, Object>> me(
            @AuthenticationPrincipal AuthenticatedUser user,
            Authentication authentication
    ) {
        if (user == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        java.util.List<String> authorities = authentication != null && authentication.getAuthorities() != null
                ? authentication.getAuthorities().stream().map(a -> a.getAuthority()).collect(Collectors.toList())
                : java.util.List.of();
        java.util.List<String> permissions = new ArrayList<>(permissionService.findPermissionCodesByRole(user.getRole()));
        permissions.sort(String::compareTo);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("userId", user.getUserId());
        body.put("username", user.getUsername());
        body.put("role", user.getRole().name());
        body.put("authorities", authorities);
        body.put("permissions", permissions);
        return ResponseEntity.ok(body);
    }

    /** Permissions à jour depuis la base (utile après ajout de droits sans se reconnecter). */
    @GetMapping("/permissions")
    public ResponseEntity<java.util.List<String>> currentPermissions(@AuthenticationPrincipal AuthenticatedUser user) {
        if (user == null || user.getRole() == null) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        java.util.List<String> permissions = new ArrayList<>(permissionService.findPermissionCodesByRole(user.getRole()));
        permissions.sort(String::compareTo);
        return ResponseEntity.ok(permissions);
    }
}
