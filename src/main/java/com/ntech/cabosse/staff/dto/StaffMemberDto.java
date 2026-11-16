package com.ntech.cabosse.staff.dto;

import com.ntech.cabosse.user.entity.UserEntity;
import com.ntech.cabosse.user.entity.UserStatus;

import java.time.Instant;
import java.util.UUID;

/** Un agent de l'éditeur, tel que la page Équipe le lit (SAAS-34). */
public record StaffMemberDto(
        UUID id,
        String email,
        String firstName,
        String lastName,
        UserStatus status,
        Instant createdAt,
        Instant lastLoginAt,
        Instant invitationExpiresAt,
        /** Profils de droits du back-office (SAAS-35). */
        java.util.List<UUID> roleIds,
        java.util.List<String> roleNames
) {
    public static StaffMemberDto from(UserEntity u, java.util.Map<UUID, String> roleNamesById) {
        java.util.List<UUID> ids = com.ntech.cabosse.staff.service.PlatformPermissionResolver.roleIdsOf(u);
        return new StaffMemberDto(u.id, u.email, u.firstName, u.lastName, u.status,
                u.createdAt, u.lastLoginAt, u.invitationExpiresAt,
                ids, ids.stream().map(roleNamesById::get).filter(java.util.Objects::nonNull).toList());
    }
}
