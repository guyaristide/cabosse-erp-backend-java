package com.ntech.cabosse.staff.dto;

import com.ntech.cabosse.staff.entity.PlatformPermission;
import com.ntech.cabosse.staff.entity.PlatformRoleEntity;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.UUID;

/** Droits et profils des agents du back-office (SAAS-35). */
public final class PlatformRoleDtos {

    private PlatformRoleDtos() {}

    /** Les droits de l'agent connecté ; admin les ouvre tous. */
    public record MyPermissionsDto(boolean admin, List<String> permissions) {}

    public record PermissionDto(String code, String domain, String domainLabel, String label) {
        public static PermissionDto from(PlatformPermission p) {
            return new PermissionDto(p.name(), p.domain().name(), p.domain().label(), p.label());
        }
    }

    public record RoleUpsertDto(
            @NotBlank(message = "{v.nom-requis}") @Size(min = 2, max = 80) String name,
            @Size(max = 300) String description,
            List<String> permissions
    ) {}

    public record RoleDto(UUID id, String name, String description, List<String> permissions,
                          boolean system, int memberCount) {
        public static RoleDto from(PlatformRoleEntity e, int memberCount) {
            List<String> perms = e.system
                    ? java.util.Arrays.stream(PlatformPermission.values()).map(Enum::name).toList()
                    : (e.permissions != null ? e.permissions : List.of());
            return new RoleDto(e.id, e.name, e.description, perms, e.system, memberCount);
        }
    }

    public record StaffRolesDto(
            @NotEmpty(message = "{v.profil-requis}") List<UUID> roleIds
    ) {}
}
