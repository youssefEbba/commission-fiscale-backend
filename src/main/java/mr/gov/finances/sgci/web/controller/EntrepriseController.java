package mr.gov.finances.sgci.web.controller;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.service.EntrepriseService;
import mr.gov.finances.sgci.web.dto.EntrepriseDto;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/entreprises")
@RequiredArgsConstructor
public class EntrepriseController {

    private final EntrepriseService service;

    @GetMapping
    @PreAuthorize("hasAuthority('entreprise.list')")
    public List<EntrepriseDto> getAll(@AuthenticationPrincipal AuthenticatedUser user) {
        return service.findAll(user);
    }

    @GetMapping("/me")
    @PreAuthorize("hasAuthority('entreprise.view.own')")
    public EntrepriseDto getMyEntreprise(@AuthenticationPrincipal AuthenticatedUser user) {
        return service.findMyEntreprise(user);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyAuthority('entreprise.list', 'entreprise.view.own')")
    public EntrepriseDto getById(@PathVariable Long id, @AuthenticationPrincipal AuthenticatedUser user) {
        return service.findById(id, user);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('entreprise.create')")
    @ResponseStatus(HttpStatus.CREATED)
    public EntrepriseDto create(@Valid @RequestBody EntrepriseDto dto) {
        return service.create(dto);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('entreprise.update')")
    public EntrepriseDto update(@PathVariable Long id, @Valid @RequestBody EntrepriseDto dto) {
        return service.update(id, dto);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('entreprise.delete')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable Long id) {
        service.deleteById(id);
    }
}
