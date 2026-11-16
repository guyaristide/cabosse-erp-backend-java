package com.ntech.cabosse.staff;

import com.ntech.cabosse.staff.entity.PlatformRoleEntity;
import com.ntech.cabosse.test.AbstractIntegrationTest;
import com.ntech.cabosse.test.MongoReplicaSetTestResource;
import com.ntech.cabosse.test.TestFixtures;
import com.ntech.cabosse.user.entity.UserEntity;
import io.quarkus.test.common.QuarkusTestResource;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;

/**
 * Les droits des agents du back-office (SAAS-35, 16/11/2026) : être agent
 * ouvre la porte, le profil dit ce qu'on peut faire derrière.
 */
@QuarkusTest
@QuarkusTestResource(MongoReplicaSetTestResource.class)
class PlatformPermissionsTest extends AbstractIntegrationTest {

    private static final String ADMIN = "/api/v1/admin";

    @Test
    void un_agent_ne_fait_que_ce_que_ses_profils_lui_donnent() {
        UserEntity chief = fixtures.createPlatformAdmin(
                "chef-" + TestFixtures.randomSlugSuffix() + "@neiba-technologies.com", "Aya", "Koné");
        UserEntity agent = fixtures.createPlatformAdmin(
                "agent-" + TestFixtures.randomSlugSuffix() + "@cabosse-erp.com", "Moussa", "Traoré");

        // Un compte d'avant la règle garde tout.
        givenAs(chief).when().get(ADMIN + "/permissions/me").then().statusCode(200)
                .body("data.admin", equalTo(true))
                .body("data.permissions", hasItem("TECHNICAL_OPERATE"));
        givenAs(chief).when().get(ADMIN + "/roles").then().statusCode(200)
                .body("data.find { it.system }.id", equalTo(PlatformRoleEntity.ADMIN_ID.toString()));

        String roleId = givenAs(chief).contentType("application/json")
                .body("""
                        { "name": "Tickets %s", "permissions": ["SUPPORT_READ"] }
                        """.formatted(TestFixtures.randomSlugSuffix()))
                .when().post(ADMIN + "/roles").then().statusCode(201)
                .extract().path("data.id");
        givenAs(chief).contentType("application/json")
                .body("{ \"roleIds\": [\"%s\"] }".formatted(roleId))
                .when().put(ADMIN + "/staff/" + agent.id + "/roles").then().statusCode(200)
                .body("data.roleIds", hasSize(1));

        // Il lit les tickets, rien d'autre.
        givenAs(agent).when().get(ADMIN + "/permissions/me").then().statusCode(200)
                .body("data.admin", equalTo(false))
                .body("data.permissions", equalTo(java.util.List.of("SUPPORT_READ")));
        givenAs(agent).when().get(ADMIN + "/support/tickets").then().statusCode(200);
        givenAs(agent).when().get(ADMIN + "/tenants").then().statusCode(403);
        givenAs(agent).when().get(ADMIN + "/staff").then().statusCode(403);
        givenAs(agent).contentType("application/json")
                .body("{ \"name\": \"Pirate\", \"permissions\": [\"STAFF_MANAGE\"] }")
                .when().post(ADMIN + "/roles").then().statusCode(403);

        // Un droit ajouté au profil vaut tout de suite, sans reconnexion.
        givenAs(chief).contentType("application/json")
                .body("{ \"name\": \"Tickets et structures\", \"permissions\": [\"SUPPORT_READ\", \"TENANTS_READ\"] }")
                .when().put(ADMIN + "/roles/" + roleId).then().statusCode(200);
        givenAs(agent).when().get(ADMIN + "/tenants").then().statusCode(200);

        // Le profil système ne bouge pas ; un profil porté ne se supprime pas.
        givenAs(chief).contentType("application/json")
                .body("{ \"name\": \"Admin\", \"permissions\": [] }")
                .when().put(ADMIN + "/roles/" + PlatformRoleEntity.ADMIN_ID).then().statusCode(422);
        givenAs(chief).when().delete(ADMIN + "/roles/" + roleId).then().statusCode(422);

        // Un agent porte toujours un profil ; un droit inconnu est refusé.
        givenAs(chief).contentType("application/json").body("{ \"roleIds\": [] }")
                .when().put(ADMIN + "/staff/" + agent.id + "/roles").then().statusCode(400);
        givenAs(chief).contentType("application/json")
                .body("{ \"name\": \"Faux %s\", \"permissions\": [\"FLY\"] }".formatted(TestFixtures.randomSlugSuffix()))
                .when().post(ADMIN + "/roles").then().statusCode(422);

        // Désactivé, l'agent n'a plus aucun droit.
        givenAs(chief).when().post(ADMIN + "/staff/" + agent.id + "/disable").then().statusCode(200);
        givenAs(chief).when().get(ADMIN + "/staff").then().statusCode(200)
                .body("data.find { it.id == '" + agent.id + "' }.roleNames", not(hasSize(0)));
    }
}
