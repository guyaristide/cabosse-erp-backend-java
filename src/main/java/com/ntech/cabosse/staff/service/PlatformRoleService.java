package com.ntech.cabosse.staff.service;

import com.ntech.cabosse.shared.audit.AuditEventType;
import com.ntech.cabosse.shared.audit.AuditService;
import com.ntech.cabosse.shared.exception.BusinessException;
import com.ntech.cabosse.shared.exception.ConflictException;
import com.ntech.cabosse.shared.exception.NotFoundException;
import com.ntech.cabosse.shared.i18n.Messages;
import com.ntech.cabosse.shared.persistence.IdGenerator;
import com.ntech.cabosse.shared.security.Roles;
import com.ntech.cabosse.shared.tenant.TenantContext;
import com.ntech.cabosse.staff.dto.PlatformRoleDtos.PermissionDto;
import com.ntech.cabosse.staff.dto.PlatformRoleDtos.RoleDto;
import com.ntech.cabosse.staff.dto.PlatformRoleDtos.RoleUpsertDto;
import com.ntech.cabosse.staff.entity.PlatformPermission;
import com.ntech.cabosse.staff.entity.PlatformRoleEntity;
import com.ntech.cabosse.staff.repository.PlatformRoleRepository;
import com.ntech.cabosse.user.entity.UserEntity;
import com.ntech.cabosse.user.repository.UserRepository;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import org.eclipse.microprofile.jwt.JsonWebToken;

import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Les profils des agents du back-office (SAAS-35) : catalogue des droits,
 * composition des profils, profils d'un agent.
 */
@ApplicationScoped
public class PlatformRoleService {

    @Inject PlatformRoleRepository roles;
    @Inject UserRepository users;
    @Inject IdGenerator idGenerator;
    @Inject AuditService audit;
    @Inject TenantContext tenantContext;
    @Inject JsonWebToken jwt;
    @Inject PlatformRoleBootstrap bootstrap;

    public List<PermissionDto> catalog() {
        return Arrays.stream(PlatformPermission.values()).map(PermissionDto::from).toList();
    }

    public List<RoleDto> list() {
        bootstrap.ensureAdmin();
        Map<UUID, Long> members = staff().stream()
                .flatMap(u -> PlatformPermissionResolver.roleIdsOf(u).stream())
                .collect(Collectors.groupingBy(id -> id, Collectors.counting()));
        return roles.listOrdered().stream()
                .map(r -> RoleDto.from(r, members.getOrDefault(r.id, 0L).intValue()))
                .toList();
    }

    public RoleDto create(RoleUpsertDto dto) {
        String name = dto.name().trim();
        if (roles.nameExists(name, null)) {
            throw new ConflictException(Messages.msg("m.prl-name-taken", name));
        }
        PlatformRoleEntity e = new PlatformRoleEntity();
        e.id = idGenerator.newId();
        e.name = name;
        e.description = blankToNull(dto.description());
        e.permissions = validCodes(dto.permissions());
        e.system = false;
        e.createdAt = Instant.now();
        e.updatedAt = e.createdAt;
        roles.persist(e);
        record("Profil du back-office créé : " + e.name + " " + e.permissions, e);
        return RoleDto.from(e, 0);
    }

    public RoleDto update(UUID id, RoleUpsertDto dto) {
        PlatformRoleEntity e = editable(id);
        String name = dto.name().trim();
        if (roles.nameExists(name, id)) {
            throw new ConflictException(Messages.msg("m.prl-name-taken", name));
        }
        e.name = name;
        e.description = blankToNull(dto.description());
        e.permissions = validCodes(dto.permissions());
        e.updatedAt = Instant.now();
        roles.update(e);
        record("Profil du back-office modifié : " + e.name + " " + e.permissions, e);
        return RoleDto.from(e, (int) holders(id).size());
    }

    public void delete(UUID id) {
        PlatformRoleEntity e = editable(id);
        if (!holders(id).isEmpty()) {
            throw new BusinessException(Messages.msg("m.prl-in-use", e.name));
        }
        roles.delete(e);
        record("Profil du back-office supprimé : " + e.name, e);
    }

    /** Vérifie et normalise les profils donnés à un agent. */
    public List<UUID> checkRoleIds(List<UUID> ids) {
        if (ids == null || ids.isEmpty()) {
            throw new BusinessException(Messages.msg("m.prl-role-required"));
        }
        bootstrap.ensureAdmin();
        List<UUID> distinct = List.copyOf(new LinkedHashSet<>(ids));
        if (roles.listByIds(distinct).size() != distinct.size()) {
            throw new NotFoundException(Messages.msg("m.prl-not-found"));
        }
        return distinct;
    }

    // ─── Internals ───

    private PlatformRoleEntity editable(UUID id) {
        PlatformRoleEntity e = roles.findById(id);
        if (e == null) throw new NotFoundException(Messages.msg("m.prl-not-found"));
        if (e.system) throw new BusinessException(Messages.msg("m.prl-system-locked", e.name));
        return e;
    }

    private List<UserEntity> holders(UUID roleId) {
        return staff().stream().filter(u -> PlatformPermissionResolver.roleIdsOf(u).contains(roleId)).toList();
    }

    /** Les agents : les comptes du tenant technique porteurs du rôle plateforme. */
    List<UserEntity> staff() {
        UUID platformId = tenantContext.tenantId();
        return users.list("tenantId", platformId).stream()
                .filter(u -> u.roles != null && u.roles.contains(Roles.PLATFORM_ADMIN))
                .toList();
    }

    private static List<String> validCodes(List<String> codes) {
        if (codes == null) return List.of();
        Set<String> out = new LinkedHashSet<>();
        for (String c : codes) {
            PlatformPermission p = PlatformPermission.ofCode(c);
            if (p == null) throw new BusinessException(Messages.msg("m.prl-unknown-permission", c));
            out.add(p.name());
        }
        return List.copyOf(out);
    }

    private void record(String description, PlatformRoleEntity e) {
        String actor;
        try { actor = jwt.getName(); } catch (Exception ex) { actor = null; }
        audit.event(AuditEventType.TENANT_ROLE_CHANGED)
                .actorEmail(actor)
                .target("platform_role", e.id.toString(), e.name)
                .tenant(tenantContext.tenantIdOrNull(), null)
                .description(description)
                .record();
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
