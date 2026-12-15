package mr.gov.finances.sgci.web.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.service.BailleurService;
import mr.gov.finances.sgci.service.ConventionService;
import mr.gov.finances.sgci.web.dto.BailleurDto;
import mr.gov.finances.sgci.web.dto.ConventionDto;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/bailleurs")
@RequiredArgsConstructor
public class BailleurController {

    private final BailleurService service;
    private final ConventionService conventionService;

    @GetMapping
    @PreAuthorize("hasAuthority('bailleur.list')")
    public List<BailleurDto> getAll() {
        return service.findAll();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('bailleur.create')")
    public BailleurDto create(@Valid @RequestBody BailleurDto dto) {
        return service.create(dto);
    }

    /** Modification d'un bailleur : Président et administrateur (décision de l'équipe, octobre 2026). */
    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('bailleur.update')")
    public BailleurDto update(@PathVariable Long id, @Valid @RequestBody BailleurDto dto) {
        return service.update(id, dto);
    }

    /** Désactiver un bailleur le retire des listes de choix, sans toucher à ses conventions. */
    @PatchMapping("/{id}/actif")
    @PreAuthorize("hasAuthority('bailleur.update')")
    public BailleurDto setActif(@PathVariable Long id, @RequestParam boolean actif) {
        return service.setActif(id, actif);
    }

    /** Conventions liées à ce bailleur, qu'il en soit le principal ou l'un des bailleurs. */
    @GetMapping("/{id}/conventions")
    @PreAuthorize("hasAnyAuthority('convention.view', 'convention.view.all')")
    public List<ConventionDto> listConventions(
            @PathVariable Long id,
            @AuthenticationPrincipal AuthenticatedUser user
    ) {
        return conventionService.findByBailleurId(id, user);
    }
}
