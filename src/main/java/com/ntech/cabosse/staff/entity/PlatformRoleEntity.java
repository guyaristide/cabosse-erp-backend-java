package com.ntech.cabosse.staff.entity;

import com.ntech.cabosse.shared.persistence.ControlPlane;
import io.quarkus.mongodb.panache.common.MongoEntity;
import io.quarkus.mongodb.panache.PanacheMongoEntityBase;
import org.bson.codecs.pojo.annotations.BsonId;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Un profil de droits des agents du back-office (SAAS-35), dans le plan
 * de contrôle.
 *
 * <p>Le profil système Administrateur détient tout et ne se modifie
 * pas : sans lui, une erreur de composition enfermerait l'éditeur hors
 * de son propre back-office. Les autres se composent librement.</p>
 */
@MongoEntity(database = ControlPlane.DATABASE, collection = ControlPlane.Collections.PLATFORM_ROLES)
public class PlatformRoleEntity extends PanacheMongoEntityBase {

    /** Identifiant fixe du profil Administrateur, le même partout. */
    public static final UUID ADMIN_ID = UUID.fromString("00000000-0000-7000-8000-00000000ad01");

    @BsonId
    public UUID id;
    public String name;
    public String description;
    public List<String> permissions = new ArrayList<>();
    public boolean system;
    public Instant createdAt;
    public Instant updatedAt;

    public PlatformRoleEntity() {}
}
