package no.unit.nva.useraccessservice.model;

import static nva.commons.apigateway.AccessRight.MANAGE_ALL_PROJECTS;
import static nva.commons.apigateway.AccessRight.MANAGE_CHANNEL_CLAIMS;
import static nva.commons.apigateway.AccessRight.MANAGE_CLINICAL_TRIALS_ALL;
import static nva.commons.apigateway.AccessRight.MANAGE_CUSTOMERS;
import static nva.commons.apigateway.AccessRight.MANAGE_DEGREE;
import static nva.commons.apigateway.AccessRight.MANAGE_DEGREE_EMBARGO;
import static nva.commons.apigateway.AccessRight.MANAGE_DOI;
import static nva.commons.apigateway.AccessRight.MANAGE_EXTERNAL_CLIENTS;
import static nva.commons.apigateway.AccessRight.MANAGE_IMPORT;
import static nva.commons.apigateway.AccessRight.MANAGE_NVI;
import static nva.commons.apigateway.AccessRight.MANAGE_NVI_CANDIDATES;
import static nva.commons.apigateway.AccessRight.MANAGE_OWN_AFFILIATION;
import static nva.commons.apigateway.AccessRight.MANAGE_OWN_RESOURCES;
import static nva.commons.apigateway.AccessRight.MANAGE_PUBLISHING_REQUESTS;
import static nva.commons.apigateway.AccessRight.MANAGE_RESOURCES_ALL;
import static nva.commons.apigateway.AccessRight.MANAGE_RESOURCES_STANDARD;
import static nva.commons.apigateway.AccessRight.MANAGE_RESOURCE_FILES;
import static nva.commons.apigateway.AccessRight.SUPPORT;
import static nva.commons.core.attempt.Try.attempt;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.collection.IsIterableContainingInAnyOrder.containsInAnyOrder;

import java.util.Arrays;
import java.util.List;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

public class DefaultRoleSourceTest {

  private final DefaultRoleSource roleSource;

  public DefaultRoleSourceTest() {
    this.roleSource = new DefaultRoleSource();
  }

  @Test
  void creatorsShouldHaveCorrectAccessRights() {
    var creatorRole = getRoleByName(RoleName.CREATOR);

    assertThat(creatorRole.getAccessRights(), containsInAnyOrder(MANAGE_OWN_RESOURCES));
  }

  private RoleDto getRoleByName(RoleName roleName) {
    return roleSource.definitionOf(roleName).orElseThrow();
  }

  @Test
  void shouldHandOutACopyThatTheCallerCanChangeWithoutChangingTheDefinition() {
    roleSource
        .definitionOf(RoleName.CREATOR)
        .orElseThrow()
        .setAccessRights(List.of(MANAGE_CUSTOMERS));

    Assertions.assertThat(getRoleByName(RoleName.CREATOR).getAccessRights())
        .containsExactly(MANAGE_OWN_RESOURCES);
  }

  @Test
  @SuppressWarnings("deprecation")
  void shouldHaveNoDefinitionForADeprecatedRole() {
    Assertions.assertThat(roleSource.definitionOf(RoleName.DEPRECATED_CURATOR)).isEmpty();
  }

  @Test
  void doiCuratorsShouldHaveCorrectAccessRights() {
    var curatorRole = getRoleByName(RoleName.DOI_CURATOR);

    assertThat(
        curatorRole.getAccessRights(), containsInAnyOrder(MANAGE_DOI, MANAGE_RESOURCES_STANDARD));
  }

  @Test
  void supportCuratorsShouldHaveCorrectAccessRights() {
    var curatorRole = getRoleByName(RoleName.SUPPORT_CURATOR);

    assertThat(
        curatorRole.getAccessRights(), containsInAnyOrder(SUPPORT, MANAGE_RESOURCES_STANDARD));
  }

  @Test
  void publishingCuratorsShouldHaveCorrectAccessRights() {
    var curatorRole = getRoleByName(RoleName.PUBLISHING_CURATOR);

    assertThat(
        curatorRole.getAccessRights(),
        containsInAnyOrder(
            MANAGE_PUBLISHING_REQUESTS, MANAGE_RESOURCES_STANDARD, MANAGE_RESOURCE_FILES));
  }

  @Test
  void nviCuratorsShouldHaveCorrectAccessRights() {
    var curatorRole = getRoleByName(RoleName.NVI_CURATOR);

    assertThat(
        curatorRole.getAccessRights(),
        containsInAnyOrder(MANAGE_NVI_CANDIDATES, MANAGE_RESOURCES_STANDARD));
  }

  @Test
  void importCandidateCuratorsShouldHaveCorrectAccessRights() {
    var importCandidateCuratorRole = getRoleByName(RoleName.INTERNAL_IMPORTER);

    assertThat(importCandidateCuratorRole.getAccessRights(), containsInAnyOrder(MANAGE_IMPORT));
  }

  @Test
  void thesisCuratorsShouldHaveCorrectAccessRights() {
    var thesisCuratorRole = getRoleByName(RoleName.THESIS_CURATOR);

    assertThat(
        thesisCuratorRole.getAccessRights(),
        containsInAnyOrder(MANAGE_RESOURCES_STANDARD, MANAGE_DEGREE));
  }

  @Test
  void thesisEmbargoCuratorsShouldHaveCorrectAccessRights() {
    var thesisEmbargoCuratorRole = getRoleByName(RoleName.EMBARGO_THESIS_CURATOR);

    assertThat(
        thesisEmbargoCuratorRole.getAccessRights(),
        containsInAnyOrder(MANAGE_RESOURCES_STANDARD, MANAGE_DEGREE_EMBARGO));
  }

  @Test
  void institutionAdminsShouldHaveCorrectAccessRights() {
    var institutionAdminRole = getRoleByName(RoleName.INSTITUTION_ADMIN);

    assertThat(institutionAdminRole.getAccessRights(), containsInAnyOrder(MANAGE_OWN_AFFILIATION));
  }

  @Test
  void appAdminsShouldHaveCorrectAccessRights() {
    var appAdminRole = getRoleByName(RoleName.APPLICATION_ADMIN);

    assertThat(
        appAdminRole.getAccessRights(),
        containsInAnyOrder(
            MANAGE_CUSTOMERS,
            MANAGE_EXTERNAL_CLIENTS,
            MANAGE_NVI,
            MANAGE_IMPORT,
            MANAGE_CHANNEL_CLAIMS));
  }

  @Test
  void editorsShouldHaveCorrectAccessRights() {
    var editorRole = getRoleByName(RoleName.EDITOR);

    assertThat(
        editorRole.getAccessRights(),
        containsInAnyOrder(MANAGE_OWN_AFFILIATION, MANAGE_RESOURCES_ALL, MANAGE_ALL_PROJECTS));
  }

  @Test
  void clinicalTrialAdminsShouldHaveCorrectAccessRights() {
    var clinicalTrialAdminRole = getRoleByName(RoleName.CLINICAL_TRIAL_ADMIN);

    assertThat(
        clinicalTrialAdminRole.getAccessRights(),
        containsInAnyOrder(MANAGE_CLINICAL_TRIALS_ALL, MANAGE_ALL_PROJECTS));
  }

  /** Writing an entry drops a role without a definition, so a new role needs one. */
  @Test
  void shouldDefineEveryRoleThatIsNotDeprecated() {
    var definedRoles = roleSource.roles().stream().map(RoleDto::getRoleName).toList();

    Assertions.assertThat(definedRoles).containsExactlyInAnyOrderElementsOf(rolesNotDeprecated());
  }

  private static List<RoleName> rolesNotDeprecated() {
    return Arrays.stream(RoleName.values()).filter(role -> !isDeprecated(role)).toList();
  }

  private static boolean isDeprecated(RoleName role) {
    return attempt(() -> RoleName.class.getField(role.name()))
        .orElseThrow()
        .isAnnotationPresent(Deprecated.class);
  }
}
