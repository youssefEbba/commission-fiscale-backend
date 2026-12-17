package mr.gov.finances.sgci.web.controller;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Size;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import mr.gov.finances.sgci.domain.entity.TexteDocument;
import mr.gov.finances.sgci.service.TexteDocumentService;
import mr.gov.finances.sgci.web.dto.TexteDocumentDto;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Les textes des documents de sortie.
 *
 * <p>La lecture est ouverte à tout compte connecté : chaque rôle qui produit un PDF (Président,
 * Trésor, administrateur…) doit y mettre le texte en vigueur. L'écriture demande
 * {@code document.textes.manage} (administrateur et Président).
 */
@RestController
@RequestMapping("/api/textes-documents")
@RequiredArgsConstructor
public class TexteDocumentController {

    private final TexteDocumentService service;

    /** Tout compte connecté : chaque rôle qui produit un PDF doit y mettre le texte en vigueur. */
    @GetMapping
    @PreAuthorize("isAuthenticated()")
    public List<TexteDocumentDto> lireModifies() {
        return service.lireModifies();
    }

    @PutMapping("/{cle}")
    @PreAuthorize("hasAuthority('document.textes.manage')")
    public TexteDocumentDto modifier(@PathVariable String cle, @Valid @RequestBody ModifierTexteRequest request) {
        return service.modifier(cle, request.getValeur());
    }

    @DeleteMapping("/{cle}")
    @PreAuthorize("hasAuthority('document.textes.manage')")
    public ResponseEntity<Void> retablir(@PathVariable String cle) {
        service.retablir(cle);
        return ResponseEntity.noContent().build();
    }

    @Data
    public static class ModifierTexteRequest {
        @Size(max = TexteDocument.VALEUR_MAX, message = "Le texte est limité à 2000 caractères")
        private String valeur;
    }
}
