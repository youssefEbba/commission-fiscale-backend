package mr.gov.finances.sgci.service;

import mr.gov.finances.sgci.web.exception.ApiErrorCode;
import mr.gov.finances.sgci.web.exception.ApiException;

import lombok.RequiredArgsConstructor;
import mr.gov.finances.sgci.domain.entity.Devise;
import mr.gov.finances.sgci.domain.enums.AuditAction;
import mr.gov.finances.sgci.repository.DeviseRepository;
import mr.gov.finances.sgci.web.dto.DeviseDto;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
@RequiredArgsConstructor
public class DeviseService {

    private final DeviseRepository repository;
    private final AuditService auditService;

    @Transactional(readOnly = true)
    public List<DeviseDto> findAll() {
        return repository.findAll().stream().map(this::toDto).toList();
    }

    @Transactional
    public DeviseDto create(DeviseDto dto) {
        if (dto.getCode() == null || dto.getCode().isBlank()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le code devise est obligatoire");
        }
        if (dto.getLibelle() == null || dto.getLibelle().isBlank()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le libellé devise est obligatoire");
        }
        String code = dto.getCode().trim().toUpperCase();
        if (repository.existsByCode(code)) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT, "Une devise avec ce code existe déjà");
        }

        Devise entity = Devise.builder()
                .code(code)
                .libelle(dto.getLibelle())
                .symbole(dto.getSymbole())
                .actif(true)
                .build();
        entity = repository.save(entity);

        DeviseDto result = toDto(entity);
        auditService.log(AuditAction.CREATE, "Devise", String.valueOf(entity.getId()), result);
        return result;
    }

    /**
     * Modifie le libellé et le symbole. Le code ne change pas : les conventions le citent en clair
     * ({@code deviseOrigine}), le changer les détacherait de leur devise.
     */
    @Transactional
    public DeviseDto update(Long id, DeviseDto dto) {
        Devise entity = trouver(id);
        if (dto.getCode() != null && !dto.getCode().isBlank()
                && !dto.getCode().trim().equalsIgnoreCase(entity.getCode())) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION,
                    "Le code d'une devise ne se modifie pas : les conventions y font référence");
        }
        if (dto.getLibelle() == null || dto.getLibelle().isBlank()) {
            throw ApiException.badRequest(ApiErrorCode.BUSINESS_RULE_VIOLATION, "Le libellé devise est obligatoire");
        }
        entity.setLibelle(dto.getLibelle().trim());
        entity.setSymbole(dto.getSymbole() == null || dto.getSymbole().isBlank() ? null : dto.getSymbole().trim());
        DeviseDto result = toDto(repository.save(entity));
        auditService.log(AuditAction.UPDATE, "Devise", String.valueOf(id), result);
        return result;
    }

    /** Active ou désactive : une devise désactivée reste lisible sur les dossiers qui la citent. */
    @Transactional
    public DeviseDto setActif(Long id, boolean actif) {
        Devise entity = trouver(id);
        entity.setActif(actif);
        DeviseDto result = toDto(repository.save(entity));
        auditService.log(AuditAction.UPDATE, "Devise", String.valueOf(id), result);
        return result;
    }

    private Devise trouver(Long id) {
        return repository.findById(id)
                .orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Devise non trouvée: " + id));
    }

    private DeviseDto toDto(Devise d) {
        return DeviseDto.builder()
                .id(d.getId())
                .code(d.getCode())
                .libelle(d.getLibelle())
                .symbole(d.getSymbole())
                .actif(d.estActive())
                .build();
    }
}
