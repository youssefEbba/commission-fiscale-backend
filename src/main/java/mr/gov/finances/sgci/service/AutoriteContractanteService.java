package mr.gov.finances.sgci.service;

import mr.gov.finances.sgci.web.exception.ApiErrorCode;
import mr.gov.finances.sgci.web.exception.ApiException;

import lombok.RequiredArgsConstructor;
import mr.gov.finances.sgci.domain.entity.AutoriteContractante;
import mr.gov.finances.sgci.domain.enums.AuditAction;
import mr.gov.finances.sgci.repository.AutoriteContractanteRepository;
import mr.gov.finances.sgci.web.dto.AutoriteContractanteDto;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class AutoriteContractanteService {

    private final AutoriteContractanteRepository repository;
    private final AuditService auditService;

    @Transactional(readOnly = true)
    public List<AutoriteContractanteDto> findAll() {
        return repository.findAll().stream().map(this::toDto).collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public AutoriteContractanteDto findById(Long id) {
        return repository.findById(id).map(this::toDto).orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Autorité contractante non trouvée: " + id));
    }

    @Transactional
    public AutoriteContractanteDto create(AutoriteContractanteDto dto) {
        if (dto.getCode() != null && repository.existsByCode(dto.getCode())) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT, "Une autorité contractante avec ce code existe déjà");
        }
        String nom = nomCompare(dto.getNom());
        if (!nom.isEmpty() && repository.findAll().stream().anyMatch(a -> nom.equals(nomCompare(a.getNom())))) {
            throw ApiException.conflict(ApiErrorCode.CONFLICT, "Une autorité contractante porte déjà ce nom");
        }
        AutoriteContractante entity = AutoriteContractante.builder()
                .nom(dto.getNom())
                .code(dto.getCode())
                .contact(dto.getContact())
                .ministereTutelleNom(dto.getMinistereTutelleNom())
                .ministereTutelleCode(dto.getMinistereTutelleCode())
                .build();
        entity = repository.save(entity);
        AutoriteContractanteDto result = toDto(entity);
        auditService.log(AuditAction.CREATE, "AutoriteContractante", String.valueOf(entity.getId()), result);
        return result;
    }

    @Transactional
    public AutoriteContractanteDto update(Long id, AutoriteContractanteDto dto) {
        AutoriteContractante entity = repository.findById(id).orElseThrow(() -> ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Autorité contractante non trouvée: " + id));
        entity.setNom(dto.getNom());
        entity.setCode(dto.getCode());
        entity.setContact(dto.getContact());
        entity.setMinistereTutelleNom(dto.getMinistereTutelleNom());
        entity.setMinistereTutelleCode(dto.getMinistereTutelleCode());
        entity = repository.save(entity);
        AutoriteContractanteDto result = toDto(entity);
        auditService.log(AuditAction.UPDATE, "AutoriteContractante", String.valueOf(id), result);
        return result;
    }

    /** Nom sans accents, casse ni ponctuation, pour reconnaître deux écritures du même. */
    static String nomCompare(String nom) {
        return nom == null ? "" : java.text.Normalizer.normalize(nom, java.text.Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(java.util.Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    @Transactional
    public void deleteById(Long id) {
        if (!repository.existsById(id)) {
            throw ApiException.notFound(ApiErrorCode.RESOURCE_NOT_FOUND, "Autorité contractante non trouvée: " + id);
        }
        auditService.log(AuditAction.DELETE, "AutoriteContractante", String.valueOf(id), null);
        repository.deleteById(id);
    }

    private AutoriteContractanteDto toDto(AutoriteContractante e) {
        return AutoriteContractanteDto.builder()
                .id(e.getId())
                .nom(e.getNom())
                .code(e.getCode())
                .contact(e.getContact())
                .ministereTutelleNom(e.getMinistereTutelleNom())
                .ministereTutelleCode(e.getMinistereTutelleCode())
                .build();
    }
}
