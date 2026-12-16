package mr.gov.finances.sgci.service;

import mr.gov.finances.sgci.domain.document.DocumentDepotPolicy;
import mr.gov.finances.sgci.web.exception.ApiErrorCode;
import mr.gov.finances.sgci.web.exception.ApiException;

import lombok.RequiredArgsConstructor;
import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.enums.DecisionCorrectionType;
import mr.gov.finances.sgci.domain.entity.DocumentCertificatCredit;
import mr.gov.finances.sgci.domain.enums.AuditAction;
import mr.gov.finances.sgci.domain.enums.ProcessusDocument;
import mr.gov.finances.sgci.domain.enums.RejetTempStatus;
import mr.gov.finances.sgci.domain.enums.ModeApposition;
import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;
import mr.gov.finances.sgci.domain.enums.TypeDocument;
import mr.gov.finances.sgci.repository.CertificatCreditRepository;
import mr.gov.finances.sgci.repository.DecisionCertificatCreditRepository;
import mr.gov.finances.sgci.repository.DocumentCertificatCreditRepository;
import mr.gov.finances.sgci.domain.enums.ProcessusDocument;
import mr.gov.finances.sgci.domain.enums.StatutCertificat;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import mr.gov.finances.sgci.service.document.VisibiliteDocumentService;
import mr.gov.finances.sgci.web.dto.DocumentCertificatCreditDto;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class DocumentCertificatCreditService {

    private final DocumentCertificatCreditRepository repository;
    private final CertificatCreditRepository certificatRepository;
    private final DecisionCertificatCreditRepository decisionRepository;
    private final MinioService minioService;
    private final AuditService auditService;
    private final DocumentRequirementValidator requirementValidator;
    private final RejetTempResponseService rejetTempResponseService;
    private final VisibiliteDocumentService visibiliteDocumentService;

    @Transactional(rollbackFor = Exception.class)
    public DocumentCertificatCreditDto upload(Long certificatCreditId, String codeDocument, String message, MultipartFile file, AuthenticatedUser user) throws IOException {
        return upload(certificatCreditId, codeDocument, message, file, null, user);
    }

    /**
     * Dépôt avec déclaration du mode d'apposition de la signature.
     *
     * <p>{@code modeApposition} nul est le cas courant : la pièce ne porte pas de signature, ou le
     * client ne le déclare pas. Le signataire n'est retenu que pour un dépôt du Président — c'est
     * sa signature qui est en jeu, pas celle de l'agent qui téléverse.
     */
    @Transactional(rollbackFor = Exception.class)
    public DocumentCertificatCreditDto upload(Long certificatCreditId, String codeDocument, String message, MultipartFile file,
                                ModeApposition modeApposition, AuthenticatedUser user) throws IOException {
        if (file.isEmpty()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le fichier est vide");
        }
        requirementValidator.validateUpload(ProcessusDocument.MISE_EN_PLACE_CI, codeDocument, file);
        assertDeposableParLActeur(codeDocument, user);

        CertificatCredit certificat = certificatRepository.findById(certificatCreditId)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + certificatCreditId));

        int nextVersion = 1;
        DocumentCertificatCredit previous = repository.findByCertificatCreditIdAndCodeDocumentAndActifTrue(certificatCreditId, codeDocument)
                .orElse(null);
        if (previous != null) {
            if (!DocumentDepotPolicy.estRecuDeDepot(codeDocument)) {
                assertReplacementAllowed(certificat, codeDocument, user);
            }
            previous.setActif(false);
            nextVersion = previous.getVersion() != null ? previous.getVersion() + 1 : 1;
        }

        boolean askedByOpenRejetTemp = decisionRepository.findByCertificatCreditIdAndDecisionAndRejetTempStatus(
                        certificat.getId(),
                        DecisionCorrectionType.REJET_TEMP,
                        RejetTempStatus.OUVERT
                ).stream().anyMatch(d -> d.getDocumentsDemandes() != null && d.getDocumentsDemandes().contains(codeDocument));

        if (askedByOpenRejetTemp && (message == null || message.isBlank())) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le message de réponse est obligatoire");
        }

        String originalFilename = file.getOriginalFilename();
        String fileUrl = minioService.uploadFile(file);

        DocumentCertificatCredit doc = DocumentCertificatCredit.builder()
                .codeDocument(codeDocument)
                .nomFichier(originalFilename != null ? originalFilename : file.getName())
                .chemin(fileUrl)
                .dateUpload(Instant.now())
                .taille(file.getSize())
                .version(nextVersion)
                .actif(true)
                .modeApposition(modeApposition)
                .signataireUtilisateurId(modeApposition != null && user != null
                        && user.getRole() == Role.PRESIDENT ? user.getUserId() : null)
                .certificatCredit(certificat)
                .build();

        doc = repository.save(doc);
        DocumentCertificatCreditDto result = toDto(doc);
        auditService.log(AuditAction.CREATE, "DocumentCertificatCredit", String.valueOf(doc.getId()), result);

        if (askedByOpenRejetTemp) {
            rejetTempResponseService.recordCertificatUploadResponse(certificat.getId(), codeDocument, message, doc, user);
        }

        return result;
    }

    /**
     * Remplacement d'un document par un administrateur (ADMIN_SI), à tout moment quel que soit le
     * statut du certificat. Motif obligatoire, journalisé dans l'audit sous
     * {@link AuditAction#ADMIN_CORRECTION}. L'ancienne version est désactivée (historique
     * conservé), pas supprimée.
     */
    @Transactional(rollbackFor = Exception.class)
    public DocumentCertificatCreditDto adminReplace(Long certificatCreditId, String codeDocument, String motif, MultipartFile file, AuthenticatedUser user) throws IOException {
        if (user == null || user.getRole() != Role.ADMIN_SI) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Correction administrateur réservée à l'administrateur système");
        }
        if (motif == null || motif.isBlank()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le motif de la correction administrateur est obligatoire");
        }
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le fichier est vide");
        }

        CertificatCredit certificat = certificatRepository.findById(certificatCreditId)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Certificat de crédit non trouvé: " + certificatCreditId));

        DocumentCertificatCredit previous = repository.findByCertificatCreditIdAndCodeDocumentAndActifTrue(certificatCreditId, codeDocument)
                .orElse(null);
        int nextVersion = 1;
        if (previous != null) {
            previous.setActif(false);
            repository.save(previous);
            nextVersion = previous.getVersion() != null ? previous.getVersion() + 1 : 1;
        }

        String originalFilename = file.getOriginalFilename();
        String fileUrl = minioService.uploadFile(file);

        DocumentCertificatCredit doc = DocumentCertificatCredit.builder()
                .codeDocument(codeDocument)
                .nomFichier(originalFilename != null ? originalFilename : file.getName())
                .chemin(fileUrl)
                .dateUpload(Instant.now())
                .taille(file.getSize())
                .version(nextVersion)
                .actif(true)
                .certificatCredit(certificat)
                .build();
        doc = repository.save(doc);
        DocumentCertificatCreditDto result = toDto(doc);
        auditService.log(AuditAction.ADMIN_CORRECTION, "DocumentCertificatCredit", String.valueOf(doc.getId()), result, motif);
        return result;
    }

    private void assertReplacementAllowed(CertificatCredit certificat, String codeDocument, AuthenticatedUser user) {
        if (certificat == null || certificat.getId() == null) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Certificat invalide");
        }
        if (user == null || user.getRole() == null) {
            throw ApiException.unauthorized(ApiErrorCode.AUTH_REQUIRED, "Utilisateur non authentifié");
        }
        if (user.getRole() != Role.AUTORITE_CONTRACTANTE) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN, "Remplacement interdit: réservé à l'Autorité Contractante");
        }
        if (certificat.getStatut() != StatutCertificat.INCOMPLETE) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Remplacement interdit: le certificat n'est pas en statut INCOMPLETE");
        }
        boolean asked = decisionRepository.findByCertificatCreditId(certificat.getId()).stream()
                .anyMatch(d -> d.getDecision() == DecisionCorrectionType.REJET_TEMP
                        && d.getRejetTempStatus() == RejetTempStatus.OUVERT
                        && d.getDocumentsDemandes() != null
                        && d.getDocumentsDemandes().contains(codeDocument));
        if (!asked) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Remplacement interdit: aucun acteur n'a demandé ce document");
        }
    }

    @Transactional(readOnly = true)
    /**
     * Les pièces d'un certificat, pour cet utilisateur.
     *
     * <p>{@code ENTREPRISE} détient {@code mise_en_place.entreprise.queue.view}, qui ouvre cette
     * liste : sans filtre, le certificat signé par le Président était lisible dès son dépôt, donc
     * avant sa validation et avant l'ouverture du crédit.
     */
    public List<DocumentCertificatCreditDto> findByCertificatCreditId(Long certificatCreditId,
                                                                      AuthenticatedUser user) {
        StatutCertificat statut = certificatRepository.findById(certificatCreditId)
                .map(CertificatCredit::getStatut)
                .orElse(null);
        return visibiliteDocumentService.filtrer(
                        ProcessusDocument.MISE_EN_PLACE_CI, statut,
                        user != null ? user.getRole() : null,
                        repository.findByCertificatCreditId(certificatCreditId),
                        DocumentCertificatCredit::getCodeDocument)
                .stream()
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<String> findActiveDocumentTypes(Long certificatCreditId) {
        return repository.findByCertificatCreditIdAndActifTrue(certificatCreditId)
                .stream()
                .map(DocumentCertificatCredit::getCodeDocument)
                .distinct()
                .collect(Collectors.toList());
    }

    /**
     * Le certificat de crédit d'impôt signé n'est déposé que par le Président ou l'administrateur qui
     * le supplée. Les autres pièces hors dépôt du processus suivent la même règle : aucune n'est
     * apportée par le demandeur ni par les directions.
     */
    private static void assertDeposableParLActeur(String codeDocument, AuthenticatedUser user) {
        if (DocumentDepotPolicy.MISE_EN_PLACE_CODES_DU_TRESOR.contains(codeDocument)) {
            if (user == null || (user.getRole() != Role.DGTCP && user.getRole() != Role.ADMIN_SI)) {
                throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                        "Le certificat à signer est préparé et déposé par la DGTCP");
            }
            return;
        }
        if (user == null || user.getRole() == null
                || DocumentDepotPolicy.estRecuDeDepot(codeDocument)
                || DocumentDepotPolicy.deposableParLeDemandeur(ProcessusDocument.MISE_EN_PLACE_CI, codeDocument)) {
            return;
        }
        if (user.getRole() != Role.PRESIDENT && user.getRole() != Role.ADMIN_SI) {
            throw ApiException.forbidden(ApiErrorCode.ROLE_FORBIDDEN,
                    "Le certificat de crédit d'impôt signé est déposé par le Président");
        }
    }

    @Transactional(readOnly = true)
    public void assertActiveDocumentPresent(Long certificatCreditId, String codeDocument) {
        assertActiveDocumentPresent(certificatCreditId, codeDocument, "avant visa");
    }

    @Transactional(readOnly = true)
    public void assertActiveDocumentPresent(Long certificatCreditId, String codeDocument, String context) {
        if (certificatCreditId == null || codeDocument == null || codeDocument.isBlank()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Document requis manquant");
        }
        boolean present = repository
                .findByCertificatCreditIdAndCodeDocumentAndActifTrue(certificatCreditId, codeDocument)
                .isPresent();
        if (!present) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Document actif requis " + context + ": " + codeDocument);
        }
    }

    private DocumentCertificatCreditDto toDto(DocumentCertificatCredit d) {
        return DocumentCertificatCreditDto.builder()
                .id(d.getId())
                .codeDocument(d.getCodeDocument())
                .nomFichier(d.getNomFichier())
                .chemin(d.getChemin())
                .dateUpload(d.getDateUpload())
                .taille(d.getTaille())
                .version(d.getVersion())
                .actif(d.getActif())
                .modeApposition(d.getModeApposition())
                .signataireUtilisateurId(d.getSignataireUtilisateurId())
                .build();
    }
}
