package mr.gov.finances.sgci.service;

import mr.gov.finances.sgci.domain.entity.CertificatCredit;
import mr.gov.finances.sgci.domain.entity.ClotureCredit;
import mr.gov.finances.sgci.domain.entity.DecisionCorrection;
import mr.gov.finances.sgci.domain.entity.DecisionUtilisationCredit;
import mr.gov.finances.sgci.domain.entity.DemandeCorrection;
import mr.gov.finances.sgci.domain.entity.TransfertCredit;
import mr.gov.finances.sgci.domain.entity.UtilisationCredit;
import mr.gov.finances.sgci.domain.enums.Role;
import mr.gov.finances.sgci.domain.enums.StatutDemande;
import mr.gov.finances.sgci.domain.enums.TypeUtilisation;
import mr.gov.finances.sgci.domain.enums.WorkflowEventCode;
import mr.gov.finances.sgci.notification.WorkflowNotificationContext;
import mr.gov.finances.sgci.security.AuthenticatedUser;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class WorkflowNotificationHelper {

    private final WorkflowNotificationDispatcher dispatcher;
    private final VisaRequirementResolver visaRequirementResolver;

    public WorkflowNotificationHelper(WorkflowNotificationDispatcher dispatcher,
                                      VisaRequirementResolver visaRequirementResolver) {
        this.dispatcher = dispatcher;
        this.visaRequirementResolver = visaRequirementResolver;
    }

    public void correctionStatut(DemandeCorrection d, StatutDemande statut, AuthenticatedUser actor,
                                 String motif, boolean finale) {
        if (d == null) {
            return;
        }
        WorkflowEventCode event = WorkflowEventCode.CORRECTION_STATUT_CHANGE;
        if (statut == StatutDemande.RECUE) {
            event = WorkflowEventCode.CORRECTION_SOUMISE;
        } else if (finale && statut == StatutDemande.ADOPTEE) {
            event = WorkflowEventCode.CORRECTION_ADOPTEE;
        } else if (statut == StatutDemande.REJETEE) {
            event = WorkflowEventCode.CORRECTION_REJET_DEFINITIF;
        }
        dispatchCorrection(event, d, actor, statut != null ? statut.name() : null, motif, true);
    }

    public void correctionDecision(DemandeCorrection d, DecisionCorrection decision, AuthenticatedUser actor) {
        if (d == null || decision == null || decision.getDecision() == null) {
            return;
        }
        String decisionType = decision.getDecision().name();
        WorkflowEventCode event = "REJET_TEMP".equals(decisionType)
                ? WorkflowEventCode.CORRECTION_REJET_TEMP
                : ("REJET".equals(decisionType) ? WorkflowEventCode.CORRECTION_REJET_DEFINITIF : WorkflowEventCode.CORRECTION_VISA);
        if ("REJET_TEMP".equals(decisionType)) {
            Map<String, Object> extra = rejetTempExtra(decision.getId(), decision.getDocumentsDemandes());
            dispatchCorrection(event, d, actor, StatutDemande.INCOMPLETE.name(), decision.getMotifRejet(), false, extra, List.of());
        } else {
            dispatchCorrection(event, d, actor, null, decision.getMotifRejet(), false);
        }
    }

    public void correctionDecision(DemandeCorrection d, String decisionType, AuthenticatedUser actor, String motif) {
        if (d == null) {
            return;
        }
        WorkflowEventCode event = "REJET_TEMP".equals(decisionType)
                ? WorkflowEventCode.CORRECTION_REJET_TEMP
                : ("REJET".equals(decisionType) ? WorkflowEventCode.CORRECTION_REJET_DEFINITIF : WorkflowEventCode.CORRECTION_VISA);
        dispatchCorrection(event, d, actor, null, motif, false);
    }

    public void correctionRejetTempResolu(DemandeCorrection d, AuthenticatedUser actor) {
        dispatchCorrection(WorkflowEventCode.CORRECTION_REJET_TEMP_RESOLU, d, actor, StatutDemande.RECEVABLE.name(), null, false);
    }

    public void correctionRejetTempReponse(DemandeCorrection d, AuthenticatedUser actor, Role emitterRole,
                                           String codeDocument, Long decisionId) {
        Map<String, Object> extra = new HashMap<>();
        if (codeDocument != null) {
            extra.put("codeDocument", codeDocument);
        }
        if (decisionId != null) {
            extra.put("decisionId", decisionId);
        }
        WorkflowNotificationContext ctx = baseCorrection(d, actor)
                .extraPayload(extra)
                .roleRecipients(emitterRole != null ? List.of(emitterRole) : List.of(Role.DGD, Role.DGTCP, Role.DGI, Role.DGB))
                .build();
        dispatcher.dispatch(WorkflowEventCode.CORRECTION_REJET_TEMP_REPONSE, ctx);
    }

    public void correctionReclamation(DemandeCorrection d, WorkflowEventCode event, AuthenticatedUser actor) {
        if (d == null) {
            return;
        }
        List<Role> roles = switch (event) {
            case CORRECTION_RECLAMATION_DEPOSEE, CORRECTION_RECLAMATION_ANNULEE ->
                    List.of(Role.DGTCP, Role.PRESIDENT);
            case CORRECTION_RECLAMATION_TRAITEE -> List.of();
            default -> List.of();
        };
        WorkflowNotificationContext ctx = baseCorrection(d, actor)
                .roleRecipients(roles)
                .build();
        if (event == WorkflowEventCode.CORRECTION_RECLAMATION_TRAITEE) {
            ctx = baseCorrection(d, actor).build();
        }
        dispatcher.dispatch(event, ctx);
    }

    private void dispatchCorrection(WorkflowEventCode event, DemandeCorrection d, AuthenticatedUser actor,
                                    String newStatus, String motif, boolean includeCommission) {
        dispatchCorrection(event, d, actor, newStatus, motif, includeCommission, Map.of(), commissionRoles(includeCommission, d));
    }

    private void dispatchCorrection(WorkflowEventCode event, DemandeCorrection d, AuthenticatedUser actor,
                                    String newStatus, String motif, boolean includeCommission,
                                    Map<String, Object> extra, List<Role> extraRoles) {
        WorkflowNotificationContext.WorkflowNotificationContextBuilder b = baseCorrection(d, actor)
                .newStatus(newStatus)
                .motif(motif)
                .extraPayload(extra);
        if (includeCommission) {
            b.roleRecipients(commissionRoles(true, d));
        } else if (extraRoles != null && !extraRoles.isEmpty()) {
            b.roleRecipients(extraRoles);
        }
        dispatcher.dispatch(event, b.build());
    }

    private WorkflowNotificationContext.WorkflowNotificationContextBuilder baseCorrection(DemandeCorrection d, AuthenticatedUser actor) {
        return WorkflowNotificationContext.builder()
                .entityType("DemandeCorrection")
                .entityId(d.getId())
                .dossierLabel(ref(d.getReference(), d.getNumero()))
                .actor(actor)
                .entrepriseId(d.getEntreprise() != null ? d.getEntreprise().getId() : null)
                .autoriteContractanteId(d.getAutoriteContractante() != null ? d.getAutoriteContractante().getId() : null);
    }

    public void certificatStatut(CertificatCredit c, String statut, AuthenticatedUser actor, WorkflowEventCode eventOverride) {
        if (c == null) {
            return;
        }
        WorkflowEventCode event = eventOverride != null ? eventOverride : WorkflowEventCode.CERTIFICAT_STATUT_CHANGE;
        if ("ENVOYEE".equals(statut)) {
            event = WorkflowEventCode.CERTIFICAT_SOUMIS;
        }
        if (c.circuitTresor()) {
            certificatStatutCircuitTresor(c, statut, actor, event);
            return;
        }
        List<Role> roles = "ENVOYEE".equals(statut) || "EN_CONTROLE".equals(statut)
                ? new ArrayList<>(visaRequirementResolver.requiredRolesForCertificat(c)) : List.of();
        dispatcher.dispatch(event, WorkflowNotificationContext.builder()
                .entityType("CertificatCredit")
                .entityId(c.getId())
                .dossierLabel(ref(c.getReference(), c.getNumero()))
                .actor(actor)
                .newStatus(statut)
                .entrepriseId(c.getEntreprise() != null ? c.getEntreprise().getId() : null)
                .roleRecipients(roles)
                .build());
    }

    /** Les membres de la Commission informés du dépôt et de l'issue d'un dossier du circuit « Trésor ». */
    private static final List<Role> MEMBRES_INFORMES = List.of(Role.DGD, Role.DGI, Role.DGB, Role.DGTCP);

    /** Au dépôt, la DGTCP n'est pas « informée » : c'est elle qui instruit (voir {@link #signalerAuTresor}). */
    private static final List<Role> MEMBRES_INFORMES_DU_DEPOT = List.of(Role.DGD, Role.DGI, Role.DGB);

    /**
     * Circuit « Trésor » : les membres reçoivent le dossier sous forme de notification seulement,
     * au dépôt et à la signature ; entre les deux, seul l'acteur suivant est prévenu.
     */
    private void certificatStatutCircuitTresor(CertificatCredit c, String statut, AuthenticatedUser actor,
                                               WorkflowEventCode event) {
        String dossier = ref(c.getReference(), c.getNumero());
        List<Role> roles;
        String message = null;
        switch (statut) {
            case "ENVOYEE" -> {
                roles = MEMBRES_INFORMES_DU_DEPOT;
                message = "Pour information : mise en place " + dossier + " déposée, instruite par le Trésor";
            }
            case "EN_VALIDATION_PRESIDENT" -> {
                roles = List.of(Role.PRESIDENT);
                message = "Crédit " + dossier + " ouvert par le Trésor : certificat à signer";
            }
            case "OUVERT" -> {
                roles = MEMBRES_INFORMES;
                message = "Pour information : certificat " + dossier + " signé par le Président, crédit ouvert";
            }
            default -> roles = List.of();
        }
        // Transmis au Président : le message s'adresse au signataire, et le crédit n'est pas encore
        // utilisable ; l'entreprise l'apprend à l'ouverture.
        boolean informerEntreprise = !"EN_VALIDATION_PRESIDENT".equals(statut);
        dispatcher.dispatch(event, WorkflowNotificationContext.builder()
                .entityType("CertificatCredit")
                .entityId(c.getId())
                .dossierLabel(dossier)
                .actor(actor)
                .newStatus(statut)
                .entrepriseId(informerEntreprise && c.getEntreprise() != null ? c.getEntreprise().getId() : null)
                .roleRecipients(roles)
                .messageOverride(message)
                .build());
        if ("ENVOYEE".equals(statut)) {
            signalerAuTresor(event, "CertificatCredit", c.getId(), dossier, actor, statut, "Mise en place " + dossier);
        }
    }

    /** Circuit « Trésor » : au dépôt, la DGTCP reçoit le dossier comme une tâche, pas comme une information. */
    private void signalerAuTresor(WorkflowEventCode event, String entityType, Long entityId, String dossier,
                                  AuthenticatedUser actor, String statut, String libelle) {
        dispatcher.dispatch(event, WorkflowNotificationContext.builder()
                .entityType(entityType)
                .entityId(entityId)
                .dossierLabel(dossier)
                .actor(actor)
                .newStatus(statut)
                .roleRecipients(List.of(Role.DGTCP))
                .messageOverride(libelle + " déposée : à prendre en charge par le Trésor")
                .build());
    }

    public void certificatDecision(CertificatCredit c, String decisionType, AuthenticatedUser actor, String motif,
                                   Set<String> documentsDemandes, Long decisionId) {
        if (c == null) {
            return;
        }
        WorkflowEventCode event = "REJET_TEMP".equals(decisionType)
                ? WorkflowEventCode.CERTIFICAT_REJET_TEMP
                : WorkflowEventCode.CERTIFICAT_VISA;
        WorkflowNotificationContext.WorkflowNotificationContextBuilder builder = baseCertificat(c, actor).motif(motif);
        if ("REJET_TEMP".equals(decisionType)) {
            Map<String, Object> extra = rejetTempExtra(decisionId, documentsDemandes);
            builder.newStatus("INCOMPLETE").extraPayload(extra);
        }
        dispatcher.dispatch(event, builder.build());
    }

    public void certificatPresidentValidation(CertificatCredit c) {
        if (c == null) {
            return;
        }
        dispatcher.dispatch(WorkflowEventCode.CERTIFICAT_PRESIDENT_VALIDATION, WorkflowNotificationContext.builder()
                .entityType("CertificatCredit")
                .entityId(c.getId())
                .dossierLabel(ref(c.getReference(), c.getNumero()))
                .newStatus("EN_VALIDATION_PRESIDENT")
                .roleRecipients(List.of(Role.PRESIDENT))
                .build());
    }

    public void certificatRejetTempResolu(CertificatCredit c, AuthenticatedUser actor) {
        dispatcher.dispatch(WorkflowEventCode.CERTIFICAT_REJET_TEMP_RESOLU, baseCertificat(c, actor)
                .newStatus("A_RECONTROLER")
                .build());
    }

    public void certificatRejetTempReponse(CertificatCredit c, AuthenticatedUser actor, Role emitterRole,
                                           String codeDocument, Long decisionId) {
        Map<String, Object> extra = new HashMap<>();
        if (codeDocument != null && !codeDocument.isBlank()) {
            extra.put("codeDocument", codeDocument);
        }
        if (decisionId != null) {
            extra.put("decisionId", decisionId);
        }
        dispatcher.dispatch(WorkflowEventCode.CERTIFICAT_REJET_TEMP_REPONSE, baseCertificat(c, actor)
                .roleRecipients(emitterRole != null ? List.of(emitterRole) : List.of(Role.DGI, Role.DGD, Role.DGTCP))
                .extraPayload(extra)
                .build());
    }

    /**
     * Le type d'une utilisation tout juste créée n'est pas encore lu : la colonne {@code type_utilisation}
     * est le discriminant, alimenté par la base. La classe, elle, est connue dès la création — sans
     * quoi une demande douane déposée était annoncée comme TVA intérieure, à la DGTCP au lieu de la DGD.
     */
    private static boolean estDouane(UtilisationCredit u) {
        return u instanceof mr.gov.finances.sgci.domain.entity.UtilisationDouaniere
                || u.getType() == TypeUtilisation.DOUANIER;
    }

    public void utilisationStatut(UtilisationCredit u, String statut, AuthenticatedUser actor, WorkflowEventCode eventOverride) {
        if (u == null) {
            return;
        }
        boolean douane = estDouane(u);
        WorkflowEventCode event = eventOverride != null ? eventOverride : mapUtilStatutEvent(douane, statut);
        List<Role> roles = u.circuitTresor()
                ? resolveUtilRolesCircuitTresor(douane, statut)
                : resolveUtilRoles(douane, statut);
        // Circuit « Trésor » : la transmission s'adresse au signataire, et les pièces restent
        // fermées à l'entreprise jusqu'à la signature ; elle est informée à l'émission.
        boolean informerEntreprise = !(u.circuitTresor() && "TRANSMISE_AU_PRESIDENT".equals(statut));
        dispatcher.dispatch(event, WorkflowNotificationContext.builder()
                .entityType("UtilisationCredit")
                .entityId(u.getId())
                .dossierLabel(utilisationLabel(u))
                .actor(actor)
                .newStatus(statut)
                .entrepriseId(informerEntreprise && u.getEntreprise() != null ? u.getEntreprise().getId() : null)
                .roleRecipients(roles)
                .messageOverride(u.circuitTresor() ? messageUtilCircuitTresor(u, douane, statut) : null)
                .build());
        if (u.circuitTresor() && "DEMANDEE".equals(statut)) {
            if (douane) {
                dispatcher.dispatch(event, WorkflowNotificationContext.builder()
                        .entityType("UtilisationCredit")
                        .entityId(u.getId())
                        .dossierLabel(utilisationLabel(u))
                        .actor(actor)
                        .newStatus(statut)
                        .roleRecipients(List.of(Role.DGD))
                        .messageOverride("Bulletin de liquidation à valider sous 48 heures — utilisation douane "
                                + utilisationLabel(u))
                        .build());
            } else {
                signalerAuTresor(event, "UtilisationCredit", u.getId(), utilisationLabel(u), actor, statut,
                        "Utilisation TVA intérieure " + utilisationLabel(u));
            }
        }
    }

    /**
     * Circuit « Trésor », douane : le bulletin est validé, la main passe au Trésor. La Douane est aussi
     * avertie quand le système a validé à sa place.
     */
    public void utilisationBulletinValide(UtilisationCredit u, AuthenticatedUser actor, boolean automatique) {
        if (u == null) {
            return;
        }
        String dossier = "utilisation douane " + utilisationLabel(u);
        dispatcher.dispatch(WorkflowEventCode.UTIL_DOUANE_VISA_DGD, WorkflowNotificationContext.builder()
                .entityType("UtilisationCredit")
                .entityId(u.getId())
                .dossierLabel(utilisationLabel(u))
                .actor(actor)
                .newStatus(u.getStatut() != null ? u.getStatut().name() : null)
                .entrepriseId(u.getEntreprise() != null ? u.getEntreprise().getId() : null)
                .roleRecipients(automatique ? List.of(Role.DGTCP, Role.DGD) : List.of(Role.DGTCP))
                .messageOverride(automatique
                        ? "Bulletin validé automatiquement, délai de la Douane dépassé : à prendre en charge par le Trésor — " + dossier
                        : "Bulletin validé par la Douane, à prendre en charge par le Trésor — " + dossier)
                .build());
    }

    /**
     * Circuit « Trésor » : l'aller-retour avec la Douane. {@code demande} : la DGTCP sollicite la
     * DGD ; sinon la DGD renvoie le bulletin corrigé à la DGTCP.
     */
    public void utilisationCorrectionDgd(UtilisationCredit u, AuthenticatedUser actor, boolean demande, String motif) {
        if (u == null) {
            return;
        }
        String dossier = utilisationLabel(u);
        String message = demande
                ? "Correction demandée par le Trésor — utilisation douane " + dossier
                        + (motif != null && !motif.isBlank() ? " : " + motif.trim() : "")
                : "Bulletin corrigé par la Douane et renvoyé au Trésor — utilisation douane " + dossier;
        dispatcher.dispatch(WorkflowEventCode.UTIL_DOUANE_STATUT_CHANGE, WorkflowNotificationContext.builder()
                .entityType("UtilisationCredit")
                .entityId(u.getId())
                .dossierLabel(dossier)
                .actor(actor)
                .newStatus(u.getStatut() != null ? u.getStatut().name() : null)
                .roleRecipients(List.of(demande ? Role.DGD : Role.DGTCP))
                .messageOverride(message)
                .build());
    }

    /**
     * Circuit « Trésor » : les membres sont informés du dépôt et de la signature ; celui qui doit agir
     * reçoit son propre message. L'aller-retour avec la Douane passe par {@link #utilisationCorrectionDgd}.
     */
    private List<Role> resolveUtilRolesCircuitTresor(boolean douane, String statut) {
        if (statut == null) {
            return List.of();
        }
        return switch (statut) {
            // En douane la DGD n'est pas « informée » : elle valide le bulletin.
            case "DEMANDEE" -> douane ? List.of(Role.DGI, Role.DGB, Role.DGTCP) : MEMBRES_INFORMES_DU_DEPOT;
            // TVA intérieure : validée par le Trésor, la DGI vise ; visée, le Trésor saisit la quittance.
            case "VALIDEE" -> douane ? List.of() : List.of(Role.DGI);
            case "VISE" -> douane ? List.of() : List.of(Role.DGTCP);
            case "CERTIFICAT_EMIS" -> MEMBRES_INFORMES;
            // Le chèque saisi, la DGTCP enregistre ses quittances.
            case "CHEQUE_SAISI" -> List.of(Role.DGTCP);
            case "TRANSMISE_AU_PRESIDENT" -> List.of(Role.PRESIDENT);
            case "REJETEE" -> List.of(Role.DGTCP);
            default -> List.of();
        };
    }

    private String messageUtilCircuitTresor(UtilisationCredit u, boolean douane, String statut) {
        String dossier = (douane ? "utilisation douane " : "utilisation TVA intérieure ") + utilisationLabel(u);
        if (statut == null) {
            return null;
        }
        return switch (statut) {
            case "DEMANDEE" -> "Pour information : " + dossier + (douane
                    ? " déposée, en attente de la validation du bulletin par la Douane"
                    : " déposée, instruite par le Trésor");
            case "VALIDEE" -> douane ? null : "Liquidation de TVA à viser par la DGI — " + dossier;
            case "VISE" -> douane ? null : "Liquidation de TVA visée par la DGI, quittance à saisir par le Trésor — " + dossier;
            case "TRANSMISE_AU_PRESIDENT" ->
                    "Certificat d'utilisation et quittances transmis par le Trésor, à signer — " + dossier;
            case "CERTIFICAT_EMIS" ->
                    "Pour information : certificat d'utilisation signé par le Président — " + dossier;
            default -> null;
        };
    }

    public void utilisationVisa(UtilisationCredit u, AuthenticatedUser actor, Role visaRole) {
        if (u == null) {
            return;
        }
        boolean douane = estDouane(u);
        WorkflowEventCode event = douane
                ? WorkflowEventCode.UTIL_DOUANE_STATUT_CHANGE
                : WorkflowEventCode.UTIL_TVA_STATUT_CHANGE;
        String role = visaRole != null ? visaRole.name()
                : (actor != null && actor.getRole() != null ? actor.getRole().name() : "");
        dispatcher.dispatch(event, WorkflowNotificationContext.builder()
                .entityType("UtilisationCredit")
                .entityId(u.getId())
                .dossierLabel(utilisationLabel(u))
                .actor(actor)
                .messageOverride("Visa " + role + " posé sur l'utilisation " + utilisationLabel(u))
                .entrepriseId(u.getEntreprise() != null ? u.getEntreprise().getId() : null)
                .build());
    }

    public void utilisationRejetTemp(UtilisationCredit u, DecisionUtilisationCredit decision, AuthenticatedUser actor) {
        if (u == null || decision == null) {
            return;
        }
        boolean douane = estDouane(u);
        Map<String, Object> extra = rejetTempExtra(decision.getId(), decision.getDocumentsDemandes());
        dispatcher.dispatch(douane ? WorkflowEventCode.UTIL_DOUANE_REJET_TEMP : WorkflowEventCode.UTIL_TVA_REJET_TEMP,
                WorkflowNotificationContext.builder()
                        .entityType("UtilisationCredit")
                        .entityId(u.getId())
                        .dossierLabel(utilisationLabel(u))
                        .actor(actor)
                        .motif(decision.getMotifRejet())
                        .newStatus("INCOMPLETE")
                        .entrepriseId(u.getEntreprise() != null ? u.getEntreprise().getId() : null)
                        .extraPayload(extra)
                        .build());
    }

    public void utilisationRejetTempResolu(UtilisationCredit u, AuthenticatedUser actor) {
        boolean douane = estDouane(u);
        dispatcher.dispatch(douane ? WorkflowEventCode.UTIL_DOUANE_REJET_TEMP_RESOLU : WorkflowEventCode.UTIL_TVA_REJET_TEMP_RESOLU,
                WorkflowNotificationContext.builder()
                        .entityType("UtilisationCredit")
                        .entityId(u.getId())
                        .dossierLabel(utilisationLabel(u))
                        .actor(actor)
                        .newStatus("A_RECONTROLER")
                        .entrepriseId(u.getEntreprise() != null ? u.getEntreprise().getId() : null)
                        .roleRecipients(douane ? List.of(Role.DGD) : List.of(Role.DGTCP))
                        .build());
    }

    public void utilisationRejetTempReponse(UtilisationCredit u, AuthenticatedUser actor, Role emitterRole, Long decisionId) {
        boolean douane = estDouane(u);
        Map<String, Object> extra = new HashMap<>();
        if (decisionId != null) {
            extra.put("decisionId", decisionId);
        }
        dispatcher.dispatch(douane ? WorkflowEventCode.UTIL_DOUANE_REJET_TEMP_REPONSE : WorkflowEventCode.UTIL_TVA_REJET_TEMP_REPONSE,
                WorkflowNotificationContext.builder()
                        .entityType("UtilisationCredit")
                        .entityId(u.getId())
                        .dossierLabel(utilisationLabel(u))
                        .actor(actor)
                        .roleRecipients(emitterRole != null ? List.of(emitterRole) : List.of(Role.DGTCP, Role.DGD))
                        .extraPayload(extra)
                        .build());
    }

    public void transfert(TransfertCredit t, WorkflowEventCode event, AuthenticatedUser actor) {
        transfert(t, event, actor, null, null);
    }

    public void transfert(TransfertCredit t, WorkflowEventCode event, AuthenticatedUser actor,
                          Long decisionId, Set<String> documentsDemandes) {
        if (t == null) {
            return;
        }
        String label = t.getCertificatCredit() != null
                ? ref(t.getCertificatCredit().getReference(), t.getCertificatCredit().getNumero())
                : ("#" + t.getId());
        Long entrepriseId = t.getCertificatCredit() != null && t.getCertificatCredit().getEntreprise() != null
                ? t.getCertificatCredit().getEntreprise().getId() : null;
        List<Role> roles = switch (event) {
            case TRANSFERT_DEMANDE, TRANSFERT_EN_COURS, TRANSFERT_ANNULE -> List.of(Role.DGTCP);
            case TRANSFERT_REJET_TEMP_RESOLU -> List.of();
            case TRANSFERT_REJET_TEMP_REPONSE -> List.of(Role.DGTCP, Role.PRESIDENT);
            case TRANSFERT_REJET_TEMP, TRANSFERT_VALIDE, TRANSFERT_REJETE -> List.of();
            default -> List.of(Role.DGTCP);
        };
        Map<String, Object> extra = rejetTempExtra(decisionId, documentsDemandes);
        dispatcher.dispatch(event, WorkflowNotificationContext.builder()
                .entityType("TransfertCredit")
                .entityId(t.getId())
                .dossierLabel(label)
                .actor(actor)
                .newStatus(t.getStatut() != null ? t.getStatut().name() : null)
                .entrepriseId(entrepriseId)
                .roleRecipients(roles)
                .extraPayload(extra)
                .build());
    }

    public void cloture(ClotureCredit cc, WorkflowEventCode event, AuthenticatedUser actor) {
        if (cc == null || cc.getCertificatCredit() == null) {
            return;
        }
        CertificatCredit c = cc.getCertificatCredit();
        List<Role> roles = switch (event) {
            case CLOTURE_PROPOSEE -> List.of(Role.PRESIDENT);
            case CLOTURE_APPROUVEE, CLOTURE_REJETEE -> List.of(Role.DGTCP);
            case CLOTURE_FINALISEE -> List.of(Role.DGTCP);
            default -> List.of();
        };
        // Étapes proposition/approbation/rejet : internes (DGTCP ↔ Président).
        // L'entreprise n'est informée qu'à la finalisation de la clôture.
        Long entrepriseId = event == WorkflowEventCode.CLOTURE_FINALISEE && c.getEntreprise() != null
                ? c.getEntreprise().getId()
                : null;
        dispatcher.dispatch(event, WorkflowNotificationContext.builder()
                .entityType("ClotureCredit")
                .entityId(cc.getId())
                .certificatCreditId(c.getId())
                .dossierLabel(ref(c.getReference(), c.getNumero()))
                .actor(actor)
                .entrepriseId(entrepriseId)
                .roleRecipients(roles)
                .motif(cc.getMotif() != null ? cc.getMotif().name() : null)
                .build());
    }

    private WorkflowNotificationContext.WorkflowNotificationContextBuilder baseCertificat(CertificatCredit c,
                                                                                          AuthenticatedUser actor) {
        Long autoriteId = c.getDemandeCorrection() != null && c.getDemandeCorrection().getAutoriteContractante() != null
                ? c.getDemandeCorrection().getAutoriteContractante().getId()
                : null;
        return WorkflowNotificationContext.builder()
                .entityType("CertificatCredit")
                .entityId(c.getId())
                .dossierLabel(ref(c.getReference(), c.getNumero()))
                .actor(actor)
                .entrepriseId(c.getEntreprise() != null ? c.getEntreprise().getId() : null)
                .autoriteContractanteId(autoriteId);
    }

    private static Map<String, Object> rejetTempExtra(Long decisionId, Set<String> documentsDemandes) {
        Map<String, Object> extra = new HashMap<>();
        if (decisionId != null) {
            extra.put("decisionId", decisionId);
        }
        if (documentsDemandes != null && !documentsDemandes.isEmpty()) {
            extra.put("documentsDemandes", new ArrayList<>(documentsDemandes));
        }
        return extra;
    }

    /**
     * Membres de la commission à notifier. La DGD (crédit extérieur) et la DGI (crédit intérieur) sont
     * filtrées lorsque leur enveloppe est nulle, afin de ne pas générer de « tâche fantôme ».
     */
    private List<Role> commissionRoles(boolean include, DemandeCorrection d) {
        if (!include) {
            return List.of();
        }
        Set<Role> required = visaRequirementResolver.requiredRolesForCorrection(d);
        List<Role> roles = new ArrayList<>();
        roles.add(Role.PRESIDENT);
        roles.addAll(required);
        return roles;
    }

    private String utilisationLabel(UtilisationCredit u) {
        if (u.getReference() != null && !u.getReference().isBlank()) {
            return u.getReference();
        }
        if (u.getCertificatCredit() != null && u.getCertificatCredit().getNumero() != null) {
            return u.getCertificatCredit().getNumero() + " / util #" + u.getId();
        }
        return "utilisation #" + u.getId();
    }

    /** Référence lisible si disponible, sinon repli sur le numéro interne — cohérent avec displayRef() côté front. */
    private static String ref(String reference, String numero) {
        return reference != null && !reference.isBlank() ? reference : numero;
    }

    private WorkflowEventCode mapUtilStatutEvent(boolean douane, String statut) {
        if (statut == null) {
            return douane ? WorkflowEventCode.UTIL_DOUANE_STATUT_CHANGE : WorkflowEventCode.UTIL_TVA_STATUT_CHANGE;
        }
        if (douane) {
            return switch (statut) {
                case "DEMANDEE" -> WorkflowEventCode.UTIL_DOUANE_SOUMISE;
                case "EN_CONTROLE_DGD", "VISE" -> WorkflowEventCode.UTIL_DOUANE_VISA_DGD;
                case "CHEQUE_SAISI" -> WorkflowEventCode.UTIL_DOUANE_CHEQUE;
                case "TRANSMISE_AU_PRESIDENT" -> WorkflowEventCode.UTIL_DOUANE_TRANSMISE_PRESIDENT;
                case "ENVOYEE_AU_TRESOR" -> WorkflowEventCode.UTIL_DOUANE_TRESOR;
                case "QUITTANCES_ENREGISTREES" -> WorkflowEventCode.UTIL_DOUANE_QUITTANCES;
                case "LIQUIDEE" -> WorkflowEventCode.UTIL_DOUANE_LIQUIDEE;
                case "CERTIFICAT_EMIS" -> WorkflowEventCode.UTIL_DOUANE_CERTIFICAT_EMIS;
                case "CLOTUREE" -> WorkflowEventCode.UTIL_DOUANE_CLOTUREE;
                case "REJETEE" -> WorkflowEventCode.UTIL_DOUANE_REJET_DEFINITIF;
                default -> WorkflowEventCode.UTIL_DOUANE_STATUT_CHANGE;
            };
        }
        return switch (statut) {
            case "DEMANDEE" -> WorkflowEventCode.UTIL_TVA_SOUMISE;
            case "APUREE" -> WorkflowEventCode.UTIL_TVA_APUREE;
            case "CERTIFICAT_EMIS" -> WorkflowEventCode.UTIL_TVA_CERTIFICAT_EMIS;
            case "QUITTANCE_DGI_ENREGISTREE" -> WorkflowEventCode.UTIL_TVA_STATUT_CHANGE;
            case "REJETEE" -> WorkflowEventCode.UTIL_TVA_REJET_DEFINITIF;
            default -> WorkflowEventCode.UTIL_TVA_STATUT_CHANGE;
        };
    }

    private List<Role> resolveUtilRoles(boolean douane, String statut) {
        if (statut == null) {
            return List.of();
        }
        if (douane) {
            return switch (statut) {
                case "DEMANDEE", "EN_CONTROLE_DGD", "VISE" -> List.of(Role.DGD);
                // Le chèque est saisi : la DGTCP envoie le dossier au Trésor.
                case "CHEQUE_SAISI" -> List.of(Role.DGTCP);
                case "ENVOYEE_AU_TRESOR", "QUITTANCES_ENREGISTREES", "CLOTUREE" -> List.of(Role.DGTCP);
                // Liquidation faite : la DGTCP transmet au Président.
                case "LIQUIDEE" -> List.of(Role.DGTCP);
                // Dossier débité et transmis : le Président corrige éventuellement, puis émet.
                case "TRANSMISE_AU_PRESIDENT" -> List.of(Role.PRESIDENT);
                // Certificat émis : la DGTCP clôture (ancien ordre : elle l'envoie au Trésor).
                case "CERTIFICAT_EMIS" -> List.of(Role.DGTCP);
                case "REJETEE" -> List.of(Role.DGD, Role.DGTCP);
                default -> List.of();
            };
        }
        return switch (statut) {
            case "DEMANDEE", "EN_VERIFICATION", "REJETEE", "INCOMPLETE", "A_RECONTROLER" ->
                    List.of(Role.DGTCP);
            // Dossier validé : la DGI délivre la quittance.
            case "VALIDEE" -> List.of(Role.DGI);
            // Quittance déposée : la DGTCP peut apurer. L'entreprise est notifiée via entrepriseId.
            case "QUITTANCE_DGI_ENREGISTREE" -> List.of(Role.DGTCP);
            // Apurement fait : la DGTCP transmet au Président.
            case "APUREE" -> List.of(Role.DGTCP);
            // Dossier débité et transmis : le Président corrige éventuellement, puis émet.
            case "TRANSMISE_AU_PRESIDENT" -> List.of(Role.PRESIDENT);
            // Certificat émis : la DGTCP clôture (ancien ordre : la DGI délivre la quittance).
            case "CERTIFICAT_EMIS" -> List.of(Role.DGTCP, Role.DGI);
            default -> List.of();
        };
    }
}
