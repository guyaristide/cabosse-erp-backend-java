package com.ntech.cabosse.user.entity;

import com.ntech.cabosse.shared.persistence.ControlPlane;
import io.quarkus.mongodb.panache.PanacheMongoEntityBase;
import io.quarkus.mongodb.panache.common.MongoEntity;
import org.bson.codecs.pojo.annotations.BsonId;

import java.time.Instant;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Utilisateur authentifiable dans Cabosse ERP. Vit dans le plan contrôle
 * ({@code cabosse_control.users}).
 *
 * <p>Un compte est une <strong>identité</strong> : adresse, nom, mot de
 * passe, langue, statut global. Ce qu'il peut faire dans une structure
 * vit dans son appartenance ({@link MembershipEntity}, une par structure,
 * SAAS-29) : une même personne peut administrer une entreprise et
 * travailler dans une autre du même groupe, avec un seul compte.</p>
 *
 * <p>{@link #tenantId} désigne sa <strong>structure d'origine</strong> :
 * celle que la connexion propose à défaut d'une dernière structure
 * visitée, et dont l'appartenance est sous-entendue tant qu'aucun
 * document ne l'a écrite. Les champs {@link #roles} (hors rôle de
 * plateforme), {@link #tenantRoleIds}, {@link #allowedSiteIds},
 * {@link #permissionExceptions} et le statut {@code DISABLED} ne servent
 * plus qu'à cette matérialisation : une fois l'appartenance écrite, c'est
 * elle qui fait foi et ces champs ne sont plus relus. Les super-admins
 * plateforme (rôle {@code PLATFORM_ADMIN}, porté par le compte) restent
 * rattachés au tenant technique « platform ».</p>
 *
 * <p>Le mot de passe est stocké hashé (BCrypt), jamais en clair. Le hash
 * n'est <strong>jamais</strong> renvoyé dans une API ({@code UserResponseDto}
 * doit l'omettre explicitement).</p>
 */
@MongoEntity(database = ControlPlane.DATABASE, collection = ControlPlane.Collections.USERS)
public class UserEntity extends PanacheMongoEntityBase {

    @BsonId
    public UUID id;

    public String email;
    public String firstName;
    public String lastName;
    /** Téléphone international ({@code +225 XX XX XX XX XX}). Optionnel. */
    public String phone;

    /**
     * Préférence de langue : {@code "fr"} ou {@code "en"}. {@code null}
     * = pas de choix explicite, le front retombe sur sa langue par défaut.
     */
    public String locale;

    /** Hash BCrypt du mot de passe. Jamais sérialisé en JSON. */
    public String passwordHash;

    /** Structure d'origine (voir la javadoc de classe). */
    public UUID tenantId;

    /**
     * Ensemble des rôles du user. Valeurs depuis
     * {@link com.ntech.cabosse.shared.security.Roles}. Vérifié au
     * démarrage par {@code ConstantsConsistencyCheck} (Phase B+).
     */
    public Set<String> roles = new HashSet<>();

    /**
     * Profils du tenant rattachés à cet utilisateur (backlog ADM-01).
     * Vide pour un administrateur, qui détient tout d'office ; vide aussi
     * pour un utilisateur à qui rien n'a encore été confié, qui n'a alors
     * accès à rien.
     */
    public java.util.List<UUID> tenantRoleIds = new java.util.ArrayList<>();

    /**
     * Profils de droits d'un agent du back-office (SAAS-35, 16/11/2026).
     *
     * <p>Laissé {@code null} à dessein pour les comptes d'avant cette
     * règle : un agent sans le champ garde le profil Administrateur, ce
     * qui reprend l'existant sans migration. Une invitation pose toujours
     * une liste, jamais vide.</p>
     */
    public java.util.List<UUID> platformRoleIds;

    /**
     * Sites de travail de l'utilisateur (backlog ADM-02). Vide : tous les
     * sites de la structure, ce qui reste le cas courant. Renseignée, la
     * liste borne le sélecteur de site : le magasinier d'un magasin
     * atterrit sur le sien sans avoir à le chercher.
     *
     * <p>C'est un confort de travail, pas une barrière : les écrans
     * restent lisibles à l'échelle de la structure, et une restriction
     * réelle demanderait de contrôler chaque opération côté serveur.</p>
     */
    public java.util.List<UUID> allowedSiteIds = new java.util.ArrayList<>();

    /**
     * Droits accordés ou retirés à cette personne seule, hors profils
     * (backlog ADM-03).
     *
     * <p>Un profil se partage : le compléter pour une personne le donne
     * à toutes celles qui le portent, et l'amputer les prive toutes.
     * Restait à fabriquer un profil sur mesure par cas particulier, ce
     * que ces exceptions évitent.</p>
     *
     * <p>Elles s'appliquent après les profils et <strong>avant</strong>
     * le filtre des capacités : une exception n'ouvre jamais un droit
     * que l'abonnement de la structure n'inclut pas, sinon elle
     * promettrait un accès qui n'existe pas.</p>
     */
    public java.util.List<UserPermissionException> permissionExceptions = new java.util.ArrayList<>();

    public UserStatus status;

    /**
     * Hash SHA-256 du token d'invitation. Renseigné quand le user est créé
     * en statut {@code INVITED}, effacé au passage en {@code ACTIVE}.
     */
    public String invitationTokenHash;

    /** Date d'expiration de l'invitation (typiquement +7 jours après création). */
    public Instant invitationExpiresAt;

    public Instant createdAt;
    public Instant updatedAt;
    public Instant lastLoginAt;

    public UserEntity() {}
}
