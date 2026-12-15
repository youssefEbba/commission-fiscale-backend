package mr.gov.finances.sgci.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import mr.gov.finances.sgci.domain.entity.AuditLog;
import mr.gov.finances.sgci.domain.enums.AuditAction;
import mr.gov.finances.sgci.repository.AuditLogRepository;
import mr.gov.finances.sgci.security.ActeurCourant;
import mr.gov.finances.sgci.web.support.VerificationPubliqueRateLimiter;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuditService {

    /** Limite pratique pour LONGTEXT (évite snapshots aberrants). */
    private static final int MAX_SNAPSHOT_CHARS = 1_000_000;

    private final AuditLogRepository repository;
    /**
     * Mapper de l'application, injecté : il embarque le module JavaTime. Un {@code new
     * ObjectMapper()} ne le fait pas et échouait sur tout DTO portant un {@code Instant}.
     */
    private final ObjectMapper objectMapper;

    /**
     * Enregistre une action (création, modification, suppression) sur une entité.
     *
     * @param action       CREATE, UPDATE ou DELETE
     * @param entityType   type d'entité (ex: DemandeCorrection, Entreprise)
     * @param entityId     id de l'objet (peut être null pour CREATE avant flush)
     * @param objectSnapshot objet à sérialiser en JSON (null pour DELETE)
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void log(AuditAction action, String entityType, String entityId, Object objectSnapshot) {
        log(action, entityType, entityId, objectSnapshot, null);
    }

    /**
     * Variante avec motif obligatoire pour {@link AuditAction#ADMIN_CORRECTION} — corrections manuelles
     * d'un administrateur système sur un document ou une information, en dehors du workflow normal.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void log(AuditAction action, String entityType, String entityId, Object objectSnapshot, String motif) {
        // Partagé avec l'historisation des statuts : deux traces du même geste doivent nommer le
        // même acteur, sinon les rapprocher devient un exercice de divination.
        ActeurCourant.Acteur acteur = ActeurCourant.lire();
        String username = acteur.username();
        Long userId = acteur.userId();

        String snapshotJson = null;
        if (objectSnapshot != null) {
            try {
                snapshotJson = objectMapper.writeValueAsString(objectSnapshot);
            } catch (JsonProcessingException e) {
                // Journalisé : un instantané perdu passait jusqu'ici totalement inaperçu.
                log.warn("Audit {} {}#{} : instantané non sérialisable ({})",
                        action, entityType, entityId, e.getOriginalMessage());
                snapshotJson = "{\"error\":\"serialization\"}";
            }
        } else if (action == AuditAction.DELETE && entityId != null) {
            snapshotJson = "{\"id\":\"" + entityId + "\",\"deleted\":true}";
        }
        snapshotJson = truncateSnapshot(snapshotJson);

        try {
            AuditLog entry = AuditLog.builder()
                    .timestamp(Instant.now())
                    .userId(userId)
                    .username(username)
                    .action(action)
                    .entityType(entityType)
                    .entityId(entityId)
                    .objectSnapshot(snapshotJson)
                    .motif(motif)
                    .build();
            repository.save(entry);
        } catch (Exception e) {
            log.warn("Échec enregistrement audit {} {} {}: {}", action, entityType, entityId, e.getMessage());
        }
    }

    /** Type d'entité des lignes de l'historique des connexions. */
    public static final String TYPE_CONNEXION = "Connexion";

    /**
     * Trace une connexion, un échec de connexion ou une déconnexion.
     *
     * <p>Distincte de {@link #log} : au moment de la connexion, l'acteur courant est encore anonyme,
     * l'identité vient donc de l'appelant. Le mot de passe n'est jamais transmis ici. L'adresse de
     * l'appelant est lue comme pour les routes publiques (derrière nginx, X-Forwarded-For).
     *
     * @param userId   compte concerné, {@code null} si l'identifiant saisi n'existe pas
     * @param username identifiant saisi ou celui du compte
     * @param motif    raison d'un refus, {@code null} pour une réussite
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, rollbackFor = Exception.class)
    public void logConnexion(AuditAction action, Long userId, String username, String motif) {
        Map<String, Object> details = new LinkedHashMap<>();
        String adresse = adresseAppelante();
        if (adresse != null) {
            details.put("adresse", adresse);
        }
        String snapshot = null;
        try {
            snapshot = details.isEmpty() ? null : objectMapper.writeValueAsString(details);
        } catch (JsonProcessingException e) {
            log.warn("Audit connexion : détails non sérialisables ({})", e.getOriginalMessage());
        }
        String identifiant = username == null || username.isBlank() ? "(vide)" : username.trim();
        if (identifiant.length() > 255) {
            identifiant = identifiant.substring(0, 255);
        }
        try {
            repository.save(AuditLog.builder()
                    .timestamp(Instant.now())
                    .userId(userId)
                    .username(identifiant)
                    .action(action)
                    .entityType(TYPE_CONNEXION)
                    .entityId(userId != null ? String.valueOf(userId) : null)
                    .objectSnapshot(snapshot)
                    .motif(motif)
                    .build());
        } catch (Exception e) {
            log.warn("Échec enregistrement audit {} pour {} : {}", action, identifiant, e.getMessage());
        }
    }

    private static String adresseAppelante() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attrs) {
            return VerificationPubliqueRateLimiter.adresseAppelante(attrs.getRequest());
        }
        return null;
    }

    private static String truncateSnapshot(String snapshotJson) {
        if (snapshotJson == null || snapshotJson.length() <= MAX_SNAPSHOT_CHARS) {
            return snapshotJson;
        }
        return snapshotJson.substring(0, MAX_SNAPSHOT_CHARS);
    }
}
