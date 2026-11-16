package com.ntech.cabosse.staff.controller;

import com.ntech.cabosse.shared.api.ApiResponse;
import com.ntech.cabosse.shared.security.Roles;
import com.ntech.cabosse.shared.tenant.TenantContext;
import com.ntech.cabosse.staff.dto.PlatformRoleDtos.MyPermissionsDto;
import com.ntech.cabosse.staff.dto.PlatformRoleDtos.RoleUpsertDto;
import com.ntech.cabosse.staff.entity.PlatformPermission;
import com.ntech.cabosse.staff.service.PlatformPermissionResolver;
import com.ntech.cabosse.staff.service.PlatformRoleService;
import com.ntech.cabosse.staff.service.RequiresPlatformPermission;
import com.ntech.cabosse.user.entity.UserEntity;
import com.ntech.cabosse.user.repository.UserRepository;
import jakarta.annotation.security.RolesAllowed;
import jakarta.inject.Inject;
import jakarta.validation.Valid;
import jakarta.ws.rs.Consumes;
import jakarta.ws.rs.DELETE;
import jakarta.ws.rs.GET;
import jakarta.ws.rs.POST;
import jakarta.ws.rs.PUT;
import jakarta.ws.rs.Path;
import jakarta.ws.rs.PathParam;
import jakarta.ws.rs.Produces;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.Response;
import org.eclipse.microprofile.openapi.annotations.Operation;
import org.eclipse.microprofile.openapi.annotations.tags.Tag;

import java.util.UUID;

/** Droits et profils des agents du back-office (SAAS-35). */
@Path("/api/v1/admin")
@Tag(name = "Admin · Profils", description = "Droits des agents de l'éditeur")
@Produces(MediaType.APPLICATION_JSON)
@RolesAllowed(Roles.PLATFORM_ADMIN)
public class AdminPlatformRoleResource {

    @Inject PlatformRoleService service;
    @Inject PlatformPermissionResolver resolver;
    @Inject UserRepository users;
    @Inject TenantContext tenantContext;

    /** Ce que l'agent connecté peut faire : le back-office s'y règle. */
    @GET
    @Path("/permissions/me")
    @Operation(summary = "Mes droits du back-office")
    public Response me() {
        UserEntity u = tenantContext.userId() != null ? users.findById(tenantContext.userId()) : null;
        boolean admin = u != null && resolver.isAdmin(u) && !resolver.of(u).isEmpty();
        return Response.ok(ApiResponse.ok(new MyPermissionsDto(admin,
                resolver.of(u).stream().map(Enum::name).toList()))).build();
    }

    @GET
    @Path("/permissions/catalog")
    @RequiresPlatformPermission({ PlatformPermission.STAFF_READ })
    @Operation(summary = "Les droits du back-office")
    public Response catalog() {
        return Response.ok(ApiResponse.ok(service.catalog())).build();
    }

    @GET
    @Path("/roles")
    @RequiresPlatformPermission({ PlatformPermission.STAFF_READ })
    @Operation(summary = "Les profils du back-office")
    public Response list() {
        return Response.ok(ApiResponse.ok(service.list())).build();
    }

    @POST
    @Path("/roles")
    @Consumes(MediaType.APPLICATION_JSON)
    @RequiresPlatformPermission({ PlatformPermission.STAFF_MANAGE })
    @Operation(summary = "Créer un profil")
    public Response create(@Valid RoleUpsertDto payload) {
        return Response.status(Response.Status.CREATED)
                .entity(ApiResponse.created(service.create(payload))).build();
    }

    @PUT
    @Path("/roles/{id}")
    @Consumes(MediaType.APPLICATION_JSON)
    @RequiresPlatformPermission({ PlatformPermission.STAFF_MANAGE })
    @Operation(summary = "Modifier un profil", description = "Le profil Administrateur ne se modifie pas.")
    public Response update(@PathParam("id") UUID id, @Valid RoleUpsertDto payload) {
        return Response.ok(ApiResponse.ok(service.update(id, payload))).build();
    }

    @DELETE
    @Path("/roles/{id}")
    @RequiresPlatformPermission({ PlatformPermission.STAFF_MANAGE })
    @Operation(summary = "Supprimer un profil", description = "Refusé tant qu'un agent le porte.")
    public Response delete(@PathParam("id") UUID id) {
        service.delete(id);
        return Response.noContent().build();
    }
}
