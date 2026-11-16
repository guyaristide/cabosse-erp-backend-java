package com.ntech.cabosse.staff.service;

import com.ntech.cabosse.shared.security.Roles;
import com.ntech.cabosse.shared.tenant.TenantContext;
import com.ntech.cabosse.staff.entity.PlatformPermission;
import com.ntech.cabosse.staff.entity.PlatformRoleEntity;
import com.ntech.cabosse.staff.repository.PlatformRoleRepository;
import com.ntech.cabosse.user.entity.UserEntity;
import com.ntech.cabosse.user.entity.UserStatus;
import com.ntech.cabosse.user.repository.UserRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Droits effectifs d'un agent du back-office (SAAS-35).
 *
 * <p>Relus à chaque appel, comme ceux des structures : un droit retiré
 * prend effet tout de suite. Le profil Administrateur détient tout ; les
 * autres donnent l'union de leurs droits. Un compte d'avant la règle,
 * sans liste de profils, garde l'Administrateur.</p>
 */
@ApplicationScoped
public class PlatformPermissionResolver {

    @Inject UserRepository users;
    @Inject PlatformRoleRepository roles;
    @Inject TenantContext tenantContext;

    public Set<PlatformPermission> current() {
        UUID userId = tenantContext.userId();
        return of(userId != null ? users.findById(userId) : null);
    }

    public Set<PlatformPermission> of(UserEntity user) {
        if (user == null || user.roles == null || !user.roles.contains(Roles.PLATFORM_ADMIN)
                || user.status == UserStatus.DISABLED) {
            return EnumSet.noneOf(PlatformPermission.class);
        }
        List<UUID> ids = roleIdsOf(user);
        if (ids.contains(PlatformRoleEntity.ADMIN_ID)) return EnumSet.allOf(PlatformPermission.class);
        Set<PlatformPermission> granted = EnumSet.noneOf(PlatformPermission.class);
        for (PlatformRoleEntity role : roles.listByIds(ids)) {
            if (role.permissions == null) continue;
            for (String code : role.permissions) {
                PlatformPermission p = PlatformPermission.ofCode(code);
                if (p != null) granted.add(p);
            }
        }
        return granted;
    }

    public boolean isAdmin(UserEntity user) {
        return roleIdsOf(user).contains(PlatformRoleEntity.ADMIN_ID);
    }

    /** Les profils d'un agent ; l'Administrateur pour un compte d'avant la règle. */
    public static List<UUID> roleIdsOf(UserEntity user) {
        return user.platformRoleIds == null ? List.of(PlatformRoleEntity.ADMIN_ID) : user.platformRoleIds;
    }
}
