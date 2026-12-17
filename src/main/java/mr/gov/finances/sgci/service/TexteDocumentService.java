package mr.gov.finances.sgci.service;

import lombok.RequiredArgsConstructor;
import mr.gov.finances.sgci.domain.entity.TexteDocument;
import mr.gov.finances.sgci.domain.enums.AuditAction;
import mr.gov.finances.sgci.repository.TexteDocumentRepository;
import mr.gov.finances.sgci.security.ActeurCourant;
import mr.gov.finances.sgci.web.dto.TexteDocumentDto;
import mr.gov.finances.sgci.web.exception.ApiErrorCode;
import mr.gov.finances.sgci.web.exception.ApiException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Les textes des documents de sortie que la Commission peut réécrire : titres, phrases, mentions et
 * signataires de la lettre d'adoption, du certificat de crédit d'impôt et des deux certificats
 * d'utilisation (crédit douanier, crédit intérieur), plus l'en-tête commun.
 *
 * <p>Les libellés des champs et la mise en page restent fixes : ils suivent les formulaires
 * officiels, et un libellé réécrit sans la mise en page qui va avec déborderait de son cadre.
 *
 * <p><b>Le référentiel des clés est fermé</b>, comme celui des réglages : une clé inconnue est
 * refusée et non créée. Chaque clé correspond à un emplacement précis du PDF ; un texte écrit sous
 * une clé qu'aucun document ne lit ne s'afficherait nulle part, et l'agent croirait l'avoir changé.
 * La même liste est dans l'écran ({@code src/lib/documentTextes.ts}), avec le texte d'origine.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class TexteDocumentService {

    public static final Set<String> CLES = Set.copyOf(List.of(
            // En-tête commun à tous les documents
            "entete.republique", "entete.devise", "entete.ministere", "entete.commission",
            // Lettre d'adoption
            "adoption.surtitre", "adoption.titre", "adoption.decision", "adoption.signataire",
            "adoption.pied_de_page",
            // Certificat de crédit d'impôt
            "certificat.surtitre", "certificat.titre", "certificat.introduction",
            "certificat.credit_douanier", "certificat.credit_interieur", "certificat.credit_total",
            "certificat.disponibilite", "certificat.validite", "certificat.lieu_date",
            "certificat.signataire", "certificat.mention_signature",
            // Certificat d'utilisation — crédit douanier
            "utilisation_douane.surtitre", "utilisation_douane.titre", "utilisation_douane.code_formulaire",
            "utilisation_douane.demande_deduction", "utilisation_douane.mention_signature",
            "utilisation_douane.validite", "utilisation_douane.visa_tresor", "utilisation_douane.signataire",
            "utilisation_douane.titre_annexe",
            // Certificat d'utilisation — crédit intérieur
            "utilisation_tva.surtitre", "utilisation_tva.titre", "utilisation_tva.demande_deduction",
            "utilisation_tva.mention_signature", "utilisation_tva.validite", "utilisation_tva.lieu_date",
            "utilisation_tva.signataire"));

    private final TexteDocumentRepository repository;
    private final AuditService auditService;

    /** Les textes réécrits ; une clé absente se lit « texte d'origine ». */
    public List<TexteDocumentDto> lireModifies() {
        return repository.findAllByOrderByCleAsc().stream()
                .filter(t -> CLES.contains(t.getCle()))
                .map(this::toDto)
                .toList();
    }

    @Transactional
    public TexteDocumentDto modifier(String cle, String valeur) {
        verifierCle(cle);
        if (valeur == null || valeur.isBlank()) {
            // Un texte vide laisserait un trou dans le document signé. Pour revenir au texte
            // d'origine, il y a la remise à zéro, qui dit ce qu'elle fait.
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Le texte ne peut pas être vide. Pour revenir au texte d'origine, utilisez « Rétablir ».");
        }
        if (valeur.length() > TexteDocument.VALEUR_MAX) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Texte trop long : " + TexteDocument.VALEUR_MAX + " caractères au plus.");
        }
        TexteDocument entity = repository.findByCle(cle)
                .orElseGet(() -> TexteDocument.builder().cle(cle).build());
        entity.setValeur(valeur);
        entity.setDateModification(Instant.now());
        entity.setModifiePar(ActeurCourant.lire().username());
        TexteDocumentDto dto = toDto(repository.save(entity));
        auditService.log(AuditAction.UPDATE, "TexteDocument", cle, dto);
        return dto;
    }

    /** Rétablit le texte d'origine : la ligne disparaît, l'écran retombe sur son texte. */
    @Transactional
    public void retablir(String cle) {
        verifierCle(cle);
        repository.findByCle(cle).ifPresent(existant -> {
            Map<String, Object> trace = new LinkedHashMap<>();
            trace.put("cle", cle);
            trace.put("texteRetire", existant.getValeur());
            repository.delete(existant);
            auditService.log(AuditAction.DELETE, "TexteDocument", cle, trace);
        });
    }

    private static void verifierCle(String cle) {
        if (cle == null || !CLES.contains(cle)) {
            throw ApiException.badRequest(ApiErrorCode.VALIDATION_FAILED,
                    "Texte inconnu : " + cle + ". Les textes des documents sont un référentiel fermé : "
                            + "un nouvel emplacement s'ajoute par livraison, avec la mise en page qui le lit.");
        }
    }

    private TexteDocumentDto toDto(TexteDocument t) {
        return TexteDocumentDto.builder()
                .cle(t.getCle())
                .valeur(t.getValeur())
                .dateModification(t.getDateModification())
                .modifiePar(t.getModifiePar())
                .build();
    }
}
