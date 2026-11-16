package com.ntech.cabosse.tenant.controller;

import com.ntech.cabosse.staff.entity.PlatformPermission;
import com.ntech.cabosse.staff.service.RequiresPlatformPermission;
import com.ntech.cabosse.shared.api.ApiResponse;
import com.ntech.cabosse.shared.api.Pagination;
import com.ntech.cabosse.shared.exception.BusinessException;
import com.ntech.cabosse.shared.exception.NotFoundException;
import com.ntech.cabosse.shared.i18n.Messages;
import com.ntech.cabosse.shared.security.Roles;
import com.ntech.cabosse.shared.tenant.TenantStatus;
import com.ntech.cabosse.shared.tenant.TenantContext;
import com.ntech.cabosse.tenant.dto.ActivateSubscriptionPayloadDto;
import com.ntech.cabosse.tenant.dto.CreateTenantPayloadDto;
import com.ntech.cabosse.tenant.dto.InviteTenantUserPayloadDto;
import com.ntech.cabosse.tenant.dto.TenantDetailResponseDto;
import com.ntech.cabosse.tenant.dto.TenantSummaryResponseDto;
import com.ntech.cabosse.tenant.dto.TenantTechnicalStatusDto;
import com.ntech.cabosse.tenant.dto.TenantUserSummaryDto;
import com.ntech.cabosse.tenant.dto.UpdateTenantPayloadDto;
import com.ntech.cabosse.tenant.service.TenantLogoService;
import com.ntech.cabosse.tenant.service.TenantMigrationService;
import com.ntech.cabosse.tenant.service.TenantProvisioningService;
import com.ntech.cabosse.tenant.service.TenantSubscriptionService;
import com.ntech.cabosse.tenant.service.TenantRegistryService;
import com.ntech.cabosse.tenant.service.TenantTechnicalService;
import com.ntech.cabosse.tenant.service.TenantUpdateService;
import com.ntech.cabosse.tenant.service.TenantUserService;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.DefaultValue;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.QueryParam;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.media.Content;
import org.eclipse.microprofile.openapi.annotations.media.Schema;
import org.eclipse.microprofile.openapi.annotations.parameters.Parameter;
import org.eclipse.microprofile.openapi.annotations.responses.APIResponse;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;
import org.jboss.resteasy.reactive.PartType;
import org.jboss.resteasy.reactive.RestForm;
import org.jboss.resteasy.reactive.multipart.FileUpload;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.util.UUID;

/**
 * API M9 d'administration des tenants. Réservée aux super-admins
 * plateforme ({@link Roles#PLATFORM_ADMIN}).
 *
 * <p>Endpoints :
 * <ul>
 *   <li>{@code GET /api/v1/admin/tenants} — liste paginée</li>
 *   <li>{@code GET /api/v1/admin/tenants/{id}} — détail complet</li>
 *   <li>{@code POST /api/v1/admin/tenants} — création (multipart : payload JSON + logo optionnel)</li>
 *   <li>{@code GET /api/v1/admin/tenants/{id}/logo} — récupère le logo binaire</li>
 * </ul>
 *
 * <p>{@code PUT /api/v1/admin/tenants/{id}} (édition JSON) et {@code PUT/DELETE /logo}
 * arrivent en B.5.</p>
 */
@Path("/api/v1/admin/tenants")
@Tag(name = "Admin · Tenants", description = "Administration des tenants Cabosse ERP")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed(Roles.PLATFORM_ADMIN)
public class TenantsResource {

    @Inject TenantRegistryService registry;
    @Inject com.ntech.cabosse.tenant.service.TenantLicenseQueryService licenseQuery;
    @Inject com.ntech.cabosse.tenant.service.TenantSuspensionService suspension;
    @Inject com.ntech.cabosse.tenant.service.LicenseMailService licenseMail;
    @Inject TenantProvisioningService provisioning;
    @Inject TenantUpdateService updateService;
    @Inject TenantLogoService logoService;
    @Inject TenantTechnicalService technicalService;
    @Inject TenantMigrationService migrationService;
    @Inject TenantSubscriptionService subscriptionService;
    @Inject TenantUserService userService;
    @Inject TenantContext tenantContext;
    @Inject com.ntech.cabosse.shared.audit.AuditService audit;
    @Inject org.eclipse.microprofile.jwt.JsonWebToken jwt;

    private String currentAdmin() {
        try { return jwt.getName() != null ? jwt.getName() : "unknown@platform"; }
        catch (Exception e) { return "unknown@platform"; }
    }

    @GET
    @Operation(summary = "Liste paginée des tenants",
            description = "Filtres optionnels par statut technique et par code de plan. Tri par "
                    + "date de création décroissante.")
    @APIResponse(responseCode = "200",
            content = @Content(schema = @Schema(implementation = TenantSummaryResponseDto.class)))
    @APIResponse(responseCode = "401", description = "Non authentifié")
    @APIResponse(responseCode = "403", description = "Pas le rôle PLATFORM_ADMIN")
    @RequiresPlatformPermission({ PlatformPermission.TENANTS_READ })
    public Response list(
            @Parameter(description = "Index de page 0-based") @QueryParam("page") @DefaultValue("0") int page,
            @Parameter(description = "Taille de page, max 100") @QueryParam("perPage") @DefaultValue("20") int perPage,
            @Parameter(description = "Filtre par statut technique") @QueryParam("status") TenantStatus status,
            @Parameter(description = "Filtre par code de plan") @QueryParam("plan") String plan
    ) {
        Pagination<TenantSummaryResponseDto> page$ = registry.list(page, perPage, status, plan);
        return Response.ok(ApiResponse.ok(page$)).build();
    }

    /**
     * Les licences de toutes les structures, l'urgence d'abord.
     *
     * <p>Savoir lesquelles arrivent à échéance demandait d'ouvrir les
     * structures une à une (demandé le 04/10/2026).</p>
     */
    @GET
    @Path("/licenses")
    @RequiresPlatformPermission({ PlatformPermission.TENANTS_READ })
    public Response licenses() {
        return Response.ok(ApiResponse.ok(
                licenseQuery.list(java.time.LocalDate.now()))).build();
    }

    /** Coupe l'accès d'une structure. Le motif est consigné au journal. */
    @POST
    @Path("/{tenantId}/suspend")
    @RequiresPlatformPermission({ PlatformPermission.TENANTS_SUSPEND })
    public Response suspend(@PathParam("tenantId") UUID tenantId,
                            @Valid com.ntech.cabosse.tenant.dto.SuspendTenantPayloadDto payload) {
        suspension.suspend(tenantId, payload == null ? null : payload.reason());
        return Response.ok(ApiResponse.ok(registry.getById(tenantId))).build();
    }

    @POST
    @Path("/{tenantId}/reactivate")
    @RequiresPlatformPermission({ PlatformPermission.TENANTS_SUSPEND })
    public Response reactivate(@PathParam("tenantId") UUID tenantId) {
        suspension.reactivate(tenantId);
        return Response.ok(ApiResponse.ok(registry.getById(tenantId))).build();
    }

    /**
     * Renvoie la confirmation de licence.
     *
     * <p>Un courrier se perd, une adresse change : le renvoyer ne doit
     * pas obliger à réactiver la licence.</p>
     */
    @POST
    @Path("/{tenantId}/license-mail")
    @RequiresPlatformPermission({ PlatformPermission.LICENSES_MANAGE })
    public Response resendLicenseMail(
            @PathParam("tenantId") UUID tenantId,
            com.ntech.cabosse.tenant.dto.ResendLicenseMailPayloadDto payload) {
        return Response.ok(ApiResponse.ok(java.util.Map.of(
                "sent", licenseMail.resend(tenantId,
                        payload == null ? java.util.List.of() : payload.notifyEmails(),
                        payload == null ? java.util.List.of() : payload.extraEmails(),
                        null)))).build();
    }

    /** Même renvoi, la facture jointe. */
    @POST
    @Path("/{tenantId}/license-mail")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @RequiresPlatformPermission({ PlatformPermission.LICENSES_MANAGE })
    public Response resendLicenseMailWithInvoice(
            @PathParam("tenantId") UUID tenantId,
            @RestForm("payload") @PartType(MediaType.APPLICATION_JSON)
            com.ntech.cabosse.tenant.dto.ResendLicenseMailPayloadDto payload,
            @RestForm("invoice") FileUpload invoice) {
        return Response.ok(ApiResponse.ok(java.util.Map.of(
                "sent", licenseMail.resend(tenantId,
                        payload == null ? java.util.List.of() : payload.notifyEmails(),
                        payload == null ? java.util.List.of() : payload.extraEmails(),
                        mailFile(invoice))))).build();
    }

    @GET
    @Path("/{tenantId}")
    @Operation(summary = "Détail d'un tenant",
            description = "Vue complète d'un tenant : identité, légal, adresse, contact, "
                    + "facturation, préférences, activités, certifications et métadonnées système.")
    @APIResponse(responseCode = "200",
            content = @Content(schema = @Schema(implementation = TenantDetailResponseDto.class)))
    @APIResponse(responseCode = "404", description = "Tenant introuvable")
    @RequiresPlatformPermission({ PlatformPermission.TENANTS_READ })
    public Response getById(@PathParam("tenantId") UUID tenantId) {
        TenantDetailResponseDto detail = registry.getById(tenantId);
        return Response.ok(ApiResponse.ok(detail)).build();
    }

    @POST
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Operation(summary = "Provisionner un nouveau tenant",
            description = "Crée un tenant complet : entrée control plane, base MongoDB dédiée, "
                    + "migrations Mongock, admin invité par mail. Le logo est optionnel. Le payload "
                    + "JSON est passé en partie 'payload' du multipart ; le logo (si fourni) en partie 'logo'.")
    @APIResponse(responseCode = "201", description = "Tenant créé",
            content = @Content(schema = @Schema(implementation = TenantDetailResponseDto.class)))
    @APIResponse(responseCode = "400", description = "Payload invalide")
    @APIResponse(responseCode = "409", description = "Slug ou e-mail admin déjà utilisé")
    @APIResponse(responseCode = "422", description = "Règle métier violée (durée d'essai manquante, activités…)")
    @RequiresPlatformPermission({ PlatformPermission.TENANTS_MANAGE })
    public Response create(
            @RestForm("payload") @PartType(MediaType.APPLICATION_JSON) @Valid CreateTenantPayloadDto payload,
            @RestForm("logo") FileUpload logo
    ) {
        byte[] logoBytes = readBytes(logo);
        String logoMimeType = logo != null ? logo.contentType() : null;

        UUID tenantId = provisioning.provision(payload, logoBytes, logoMimeType, logoService);
        TenantDetailResponseDto detail = registry.getById(tenantId);

        return Response
                .created(URI.create("/api/v1/admin/tenants/" + tenantId))
                .entity(ApiResponse.created(detail))
                .build();
    }

    @PUT
    @Path("/{tenantId}")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Met à jour un tenant existant",
            description = "Met à jour tous les champs métier du tenant en une transaction. "
                    + "Le slug, les credentials admin et le logo ne sont pas affectés par cet endpoint "
                    + "(endpoints dédiés).")
    @APIResponse(responseCode = "200", description = "Tenant mis à jour",
            content = @Content(schema = @Schema(implementation = TenantDetailResponseDto.class)))
    @APIResponse(responseCode = "400", description = "Payload invalide")
    @APIResponse(responseCode = "404", description = "Tenant introuvable")
    @APIResponse(responseCode = "422", description = "Règle métier violée")
    @RequiresPlatformPermission({ PlatformPermission.TENANTS_MANAGE })
    public Response update(@PathParam("tenantId") UUID tenantId,
                           @Valid UpdateTenantPayloadDto payload) {
        TenantDetailResponseDto before = registry.getById(tenantId);
        String previousPlan = before != null ? before.planCode() : null;
        updateService.update(tenantId, payload);
        TenantDetailResponseDto detail = registry.getById(tenantId);

        // Audit générique de la modification + audit dédié si le plan a changé.
        audit.event(com.ntech.cabosse.shared.audit.AuditEventType.TENANT_UPDATED)
                .actorEmail(currentAdmin())
                .target("tenant", tenantId.toString(), detail.name())
                .tenant(tenantId, detail.name())
                .description("Mise à jour du tenant « " + detail.name() + " »")
                .record();
        String newPlan = detail.planCode();
        if (newPlan != null && !newPlan.equals(previousPlan)) {
            audit.event(com.ntech.cabosse.shared.audit.AuditEventType.TENANT_PLAN_CHANGED)
                    .actorEmail(currentAdmin())
                    .target("tenant", tenantId.toString(), detail.name())
                    .tenant(tenantId, detail.name())
                    .description("Changement de plan : " + previousPlan + " vers " + newPlan)
                    .payload(java.util.Map.of(
                            "from", previousPlan != null ? previousPlan : "",
                            "to", newPlan
                    ))
                    .record();
        }
        return Response.ok(ApiResponse.ok(detail)).build();
    }

    @PUT
    @Path("/{tenantId}/logo")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Operation(summary = "Remplace le logo d'un tenant",
            description = "Upload un nouveau logo (PNG, JPEG, SVG ou WebP, 1 Mo max). "
                    + "Remplace le logo précédent s'il existe.")
    @APIResponse(responseCode = "204", description = "Logo enregistré")
    @APIResponse(responseCode = "404", description = "Tenant introuvable")
    @APIResponse(responseCode = "422", description = "Logo invalide (taille ou type MIME)")
    @RequiresPlatformPermission({ PlatformPermission.TENANTS_MANAGE })
    public Response replaceLogo(@PathParam("tenantId") UUID tenantId,
                                @RestForm("logo") FileUpload logo) {
        byte[] bytes = readBytes(logo);
        if (bytes == null) {
            throw new BusinessException(Messages.msg("m.tnt-logo-part-missing"));
        }
        logoService.attachLogo(tenantId, bytes, logo.contentType(), tenantContext.userId());
        return Response.noContent().build();
    }

    @DELETE
    @Path("/{tenantId}/logo")
    @Operation(summary = "Supprime le logo d'un tenant",
            description = "No-op si le tenant n'a pas de logo.")
    @APIResponse(responseCode = "204", description = "Logo supprimé (ou inexistant)")
    @APIResponse(responseCode = "404", description = "Tenant introuvable")
    @RequiresPlatformPermission({ PlatformPermission.TENANTS_MANAGE })
    public Response deleteLogo(@PathParam("tenantId") UUID tenantId) {
        logoService.detachLogo(tenantId, tenantContext.userId());
        return Response.noContent().build();
    }

    @GET
    @Path("/{tenantId}/users")
    @Operation(summary = "Liste des utilisateurs d'un tenant",
            description = "Retourne tous les utilisateurs rattachés à ce tenant, triés par date "
                    + "de création décroissante. Inclut les invités en attente d'activation.")
    @APIResponse(responseCode = "200",
            content = @Content(schema = @Schema(implementation = TenantUserSummaryDto.class)))
    @APIResponse(responseCode = "404", description = "Tenant introuvable")
    @RequiresPlatformPermission({ PlatformPermission.TENANTS_READ })
    public Response listUsers(@PathParam("tenantId") UUID tenantId) {
        return Response.ok(ApiResponse.ok(userService.listByTenant(tenantId))).build();
    }

    @POST
    @Path("/{tenantId}/users")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Inviter un nouvel utilisateur sur un tenant",
            description = "Crée un compte en statut INVITED, génère un token d'invitation et "
                    + "envoie un mail au destinataire avec un lien d'activation (valide 7 jours).")
    @APIResponse(responseCode = "201", description = "Utilisateur invité",
            content = @Content(schema = @Schema(implementation = TenantUserSummaryDto.class)))
    @APIResponse(responseCode = "409", description = "E-mail déjà utilisé")
    @APIResponse(responseCode = "422", description = "Rôle non assignable")
    @RequiresPlatformPermission({ PlatformPermission.TENANT_USERS_MANAGE })
    public Response inviteUser(
            @PathParam("tenantId") UUID tenantId,
            @Valid InviteTenantUserPayloadDto payload
    ) {
        TenantUserSummaryDto invited = userService.invite(tenantId, payload);
        return Response.status(Response.Status.CREATED)
                .entity(ApiResponse.created(invited))
                .build();
    }

    @POST
    @Path("/{tenantId}/users/{userId}/reset-password")
    @Operation(summary = "Réinitialiser le mot de passe d'un utilisateur",
            description = "Génère un nouveau token, invalide l'ancien hash et envoie un mail "
                    + "à l'utilisateur avec un lien pour définir un nouveau mot de passe. "
                    + "Le compte repasse en statut INVITED jusqu'à activation.")
    @APIResponse(responseCode = "204", description = "Mail de reset envoyé")
    @APIResponse(responseCode = "404", description = "Utilisateur introuvable")
    @APIResponse(responseCode = "422", description = "Compte désactivé")
    @RequiresPlatformPermission({ PlatformPermission.TENANT_USERS_MANAGE })
    public Response resetUserPassword(
            @PathParam("tenantId") UUID tenantId,
            @PathParam("userId") UUID userId
    ) {
        userService.resetPassword(tenantId, userId);
        return Response.noContent().build();
    }

    @GET
    @Path("/{tenantId}/technical")
    @Operation(summary = "Statut technique d'un tenant",
            description = "Vue diagnostic pour un agent plateforme : taille de la base MongoDB "
                    + "du tenant, statistiques par collection, historique Mongock, fréquence de "
                    + "backup et 5 derniers snapshots. Lecture seule, agrégée à la volée.")
    @APIResponse(responseCode = "200", description = "Statut technique consolidé",
            content = @Content(schema = @Schema(implementation = TenantTechnicalStatusDto.class)))
    @APIResponse(responseCode = "404", description = "Tenant introuvable")
    @RequiresPlatformPermission({ PlatformPermission.TENANTS_READ })
    public Response getTechnicalStatus(@PathParam("tenantId") UUID tenantId) {
        return Response.ok(ApiResponse.ok(technicalService.getStatus(tenantId))).build();
    }

    @POST
    @Path("/{tenantId}/migrations")
    @Operation(summary = "Relance les migrations Mongock d'un tenant",
            description = "Applique les migrations en attente sur la base du tenant. Idempotent "
                    + "(un changeUnit déjà appliqué n'est pas rejoué). Réservé à la reprise après "
                    + "échec ou à l'application ciblée en debug : le démarrage de l'application "
                    + "migre déjà automatiquement tous les tenants opérationnels. Renvoie le "
                    + "statut technique rafraîchi.")
    @APIResponse(responseCode = "200", description = "Migrations appliquées, statut technique à jour",
            content = @Content(schema = @Schema(implementation = TenantTechnicalStatusDto.class)))
    @APIResponse(responseCode = "404", description = "Tenant introuvable")
    @RequiresPlatformPermission({ PlatformPermission.TECHNICAL_OPERATE })
    public Response runMigrations(@PathParam("tenantId") UUID tenantId) {
        migrationService.runMigrationsFor(tenantId);
        return Response.ok(ApiResponse.ok(technicalService.getStatus(tenantId))).build();
    }

    @POST
    @Path("/{tenantId}/subscription")
    @Consumes(MediaType.APPLICATION_JSON)
    @Operation(summary = "Active l'abonnement d'un tenant",
            description = "Attache un plan tarifaire sur une période bornée (plan + cycle + nombre "
                    + "de cycles) et bascule le tenant en PRODUCTION. Réactive l'accès si le tenant "
                    + "était suspendu. Réservé au super-admin : geste commercial, reprise d'un "
                    + "abonnement client échoué, correction manuelle. Renvoie la fiche à jour.")
    @APIResponse(responseCode = "200", description = "Abonnement activé, tenant à jour",
            content = @Content(schema = @Schema(implementation = TenantDetailResponseDto.class)))
    @APIResponse(responseCode = "404", description = "Tenant introuvable")
    @APIResponse(responseCode = "422", description = "Tenant non opérationnel ou plan inconnu/inactif")
    @RequiresPlatformPermission({ PlatformPermission.LICENSES_MANAGE })
    public Response activateSubscription(@PathParam("tenantId") UUID tenantId,
                                         @Valid ActivateSubscriptionPayloadDto payload) {
        subscriptionService.activate(tenantId, payload);
        return Response.ok(ApiResponse.ok(registry.getById(tenantId))).build();
    }

    /**
     * Active l'abonnement en joignant la facture au courrier.
     *
     * <p>Même geste que la variante JSON, le fichier en plus : la
     * facture part avec le courrier qui l'annonce, plutôt que de suivre
     * dans un second message que le destinataire devrait rapprocher
     * (demandé le 05/10/2026).</p>
     */
    @POST
    @Path("/{tenantId}/subscription")
    @Consumes(MediaType.MULTIPART_FORM_DATA)
    @Operation(summary = "Active l'abonnement avec la facture jointe")
    @RequiresPlatformPermission({ PlatformPermission.LICENSES_MANAGE })
    public Response activateSubscriptionWithInvoice(
            @PathParam("tenantId") UUID tenantId,
            @RestForm("payload") @PartType(MediaType.APPLICATION_JSON)
            @Valid ActivateSubscriptionPayloadDto payload,
            @RestForm("invoice") FileUpload invoice) {
        subscriptionService.activate(tenantId, payload, mailFile(invoice));
        return Response.ok(ApiResponse.ok(registry.getById(tenantId))).build();
    }

    /**
     * Retire la licence d'une structure.
     *
     * <p>Distinct de la suspension, qui coupe l'accès d'une structure
     * qui garde son contrat. Retirer efface un contrat saisi par erreur
     * ou qui n'a jamais eu lieu, sans toucher à l'accès.</p>
     */
    @DELETE
    @Path("/{tenantId}/subscription")
    @Operation(summary = "Retire la licence d'une structure",
            description = "Efface l'abonnement et ramène le statut commercial à l'essai. "
                    + "Ne coupe pas l'accès : c'est la suspension qui le fait.")
    @APIResponse(responseCode = "200", description = "Licence retirée, tenant à jour")
    @APIResponse(responseCode = "404", description = "Tenant introuvable")
    @APIResponse(responseCode = "422", description = "Aucune licence à retirer")
    @RequiresPlatformPermission({ PlatformPermission.LICENSES_MANAGE })
    public Response removeSubscription(@PathParam("tenantId") UUID tenantId,
                                       @QueryParam("reason") String reason) {
        subscriptionService.removeSubscription(tenantId, reason);
        return Response.ok(ApiResponse.ok(registry.getById(tenantId))).build();
    }

    @GET
    @Path("/{tenantId}/logo")
    @jakarta.annotation.security.PermitAll
    @Operation(summary = "Récupère le binaire du logo d'un tenant",
            description = "Sert le fichier brut avec le bon Content-Type. Public (pas de "
                    + "Bearer requis) pour pouvoir être utilisé directement comme src d'un "
                    + "<img>. L'UUID tenant fait office d'identifiant non énumérable ; les "
                    + "logos sont des identifiants de marque, pas une donnée sensible. Si "
                    + "besoin de durcir, basculer sur des URLs signées (Phase D).")
    @APIResponse(responseCode = "200", description = "Logo trouvé, renvoyé en binaire")
    @APIResponse(responseCode = "404", description = "Pas de logo pour ce tenant")
    @Produces({"image/png", "image/jpeg", "image/svg+xml", "image/webp", "application/octet-stream"})
    @RequiresPlatformPermission({ PlatformPermission.TENANTS_READ })
    public Response getLogo(@PathParam("tenantId") UUID tenantId) {
        TenantLogoService.LogoStream stream = logoService.openLogo(tenantId);
        return Response.ok((jakarta.ws.rs.core.StreamingOutput) output -> {
                    try (var in = stream.content()) {
                        in.transferTo(output);
                    }
                })
                .type(stream.mimeType())
                .header("Content-Length", stream.sizeBytes())
                .header("Cache-Control", "private, max-age=300")
                // Un logo vectoriel déposé avant le 17/10/2026 peut porter
                // du script : ouvert directement, il s'exécuterait sur
                // l'origine de l'API. La politique ci-dessous ne lui
                // laisse que ses styles, et ne gêne pas une balise <img>.
                .header("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'")
                .header("Content-Disposition", "inline; filename=\"logo\"")
                .build();
    }

    /** Le fichier du formulaire, prêt à partir en pièce jointe. */
    private static com.ntech.cabosse.settings.mail.MailFile mailFile(FileUpload upload) {
        byte[] content = readBytes(upload);
        if (content == null) return null;
        return new com.ntech.cabosse.settings.mail.MailFile(
                upload.fileName(), upload.contentType(), content);
    }

    private static byte[] readBytes(FileUpload upload) {
        if (upload == null || upload.size() == 0) return null;
        try {
            return Files.readAllBytes(upload.uploadedFile());
        } catch (IOException e) {
            throw new BusinessException(Messages.msg("m.tnt-logo-read-failed"), e);
        }
    }
}
