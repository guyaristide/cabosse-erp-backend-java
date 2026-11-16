package com.ntech.cabosse.staff.repository;

import com.ntech.cabosse.staff.entity.PlatformRoleEntity;
import io.quarkus.mongodb.panache.PanacheMongoRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import org.bson.Document;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Les profils des agents du back-office. */
@ApplicationScoped
public class PlatformRoleRepository implements PanacheMongoRepositoryBase<PlatformRoleEntity, UUID> {

    /** Le profil système d'abord, puis par nom. */
    public List<PlatformRoleEntity> listOrdered() {
        return findAll(io.quarkus.panache.common.Sort
                .by("system", io.quarkus.panache.common.Sort.Direction.Descending)
                .and("name")).list();
    }

    public List<PlatformRoleEntity> listByIds(Collection<UUID> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        return find(new Document("_id", new Document("$in", List.copyOf(ids)))).list();
    }

    public boolean nameExists(String name, UUID exceptId) {
        Document f = new Document("name", java.util.regex.Pattern.compile(
                "^" + java.util.regex.Pattern.quote(name.trim()) + "$",
                java.util.regex.Pattern.CASE_INSENSITIVE));
        if (exceptId != null) f.append("_id", new Document("$ne", exceptId));
        return count(f) > 0;
    }
}
