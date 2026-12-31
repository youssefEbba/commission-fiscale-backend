package mr.gov.finances.sgci.web.controller;

import java.util.List;
import java.util.Map;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import mr.gov.finances.sgci.service.archive.RattachementArchiveService;
import mr.gov.finances.sgci.web.dto.archive.ArchiveCreditAdminDtos.CompletionRequest;
import mr.gov.finances.sgci.web.dto.archive.ArchiveCreditAdminDtos.CreditARattacherDto;

/**
 * Crédits repris de l'ancienne application dont une entité manque encore : les lister, et rattacher
 * l'entreprise, l'autorité, la convention ou le marché au moment où ils sont connus.
 */
@RestController
@RequestMapping("/api/archive/rattachements")
@RequiredArgsConstructor
@Tag(name = "Archive", description = "Reprise des crédits d'impôt de l'ancienne application")
public class RattachementArchiveController {

    private final RattachementArchiveService service;

    @GetMapping
    @PreAuthorize("hasAuthority('archive.rattacher')")
    @Operation(summary = "Crédits repris auxquels il manque une entité")
    public List<CreditARattacherDto> aRattacher() {
        return service.aRattacher();
    }

    @PostMapping("/rapprocher")
    @PreAuthorize("hasAuthority('archive.rattacher')")
    @Operation(summary = "Relancer le rattachement automatique de tous les crédits repris incomplets")
    public Map<String, Integer> rapprocher() {
        return Map.of("completes", service.rapprocherTout());
    }

    @PatchMapping("/{certificatId}")
    @PreAuthorize("hasAuthority('archive.rattacher')")
    @Operation(summary = "Rattacher une ou plusieurs entités manquantes à un crédit repris")
    public CreditARattacherDto completer(@PathVariable Long certificatId, @RequestBody CompletionRequest request) {
        return service.completer(certificatId, request);
    }
}
