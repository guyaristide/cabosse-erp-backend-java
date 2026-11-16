package com.ntech.cabosse.staff.service;

import com.ntech.cabosse.shared.persistence.IdGenerator;
import com.ntech.cabosse.staff.entity.PlatformPermission;
import com.ntech.cabosse.staff.entity.PlatformRoleEntity;
import com.ntech.cabosse.staff.repository.PlatformRoleRepository;
import io.quarkus.runtime.StartupEvent;
import jakarta.annotation.Priority;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.inject.Inject;
import org.jboss.logging.Logger;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static com.ntech.cabosse.staff.entity.PlatformPermission.*;

/**
 * Pose les profils du back-office au démarrage (SAAS-35).
 *
 * <p>L'Administrateur est garanti à chaque démarrage. Les trois profils
 * de départ ne se posent qu'une fois, sur une collection vide : un
 * profil supprimé ou renommé par l'éditeur ne revient pas.</p>
 */
@ApplicationScoped
public class PlatformRoleBootstrap {

    @Inject PlatformRoleRepository roles;
    @Inject IdGenerator idGenerator;
    @Inject Logger log;

    void onStart(@Observes @Priority(2700) StartupEvent ev) {
        try {
            seed();
        } catch (Exception e) {
            log.errorf(e, "Platform roles bootstrap failed");
        }
    }

    public void seed() {
        boolean empty = roles.count() == 0;
        ensureAdmin();
        if (!empty) return;
        seedDefaults();
    }

    /** Le profil Administrateur, reposé s'il manque : tout agent d'avant la règle le porte. */
    public void ensureAdmin() {
        if (roles.findById(PlatformRoleEntity.ADMIN_ID) == null) {
            PlatformRoleEntity admin = role("Administrateur",
                    "Tous les droits du back-office. Ne se modifie pas.", List.of());
            admin.id = PlatformRoleEntity.ADMIN_ID;
            admin.system = true;
            roles.persist(admin);
        }
    }

    private void seedDefaults() {
        roles.persist(role("Commercial",
                "Prospects, suivi des structures et lecture de l'assistance.",
                List.of(TENANTS_READ, CRM_READ, CRM_MANAGE, SUPPORT_READ)));
        roles.persist(role("Assistance",
                "Tickets, comptes des structures et diagnostics.",
                List.of(TENANTS_READ, TENANT_USERS_MANAGE, SUPPORT_READ, SUPPORT_MANAGE,
                        CRM_READ, DIAGNOSTICS_READ, AUDIT_READ)));
        roles.persist(role("Lecture seule",
                "Consulte tout le back-office, ne modifie rien.",
                Arrays.stream(PlatformPermission.values())
                        .filter(p -> p.name().endsWith("_READ")).toList()));
        log.info("Platform roles seeded");
    }

    private PlatformRoleEntity role(String name, String description, List<PlatformPermission> perms) {
        PlatformRoleEntity e = new PlatformRoleEntity();
        e.id = idGenerator.newId();
        e.name = name;
        e.description = description;
        e.permissions = perms.stream().map(Enum::name).toList();
        e.createdAt = Instant.now();
        e.updatedAt = e.createdAt;
        return e;
    }
}
