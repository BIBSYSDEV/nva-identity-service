package no.unit.nva;

import static no.unit.nva.testutils.RandomDataGenerator.FAKER;
import static no.unit.nva.testutils.RandomDataGenerator.randomInteger;
import static nva.commons.core.attempt.Try.attempt;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import no.unit.nva.identifiers.OrganizationIdentifier;
import no.unit.nva.useraccessservice.model.DefaultRoleSource;
import no.unit.nva.useraccessservice.model.RoleDto;
import no.unit.nva.useraccessservice.model.RoleName;
import no.unit.nva.useraccessservice.model.ViewingScope;
import nva.commons.core.Environment;

public final class RandomUserDataGenerator {

  /** Read here, since the customer tests lack the other variables ServiceConstants needs. */
  private static final String API_DOMAIN = new Environment().readEnv("API_DOMAIN");

  /** Starts above every institution number the tests write out, such as 185 and 20754. */
  private static final AtomicInteger NEXT_INSTITUTION_NUMBER = new AtomicInteger(100_000);

  private static final List<RoleDto> DEFINED_ROLES = new DefaultRoleSource().roles();

  /** Only the roles defined in code, since a stored user loses any other role. */
  private static final List<RoleName> DEFINED_ROLE_NAMES =
      DEFINED_ROLES.stream().map(RoleDto::getRoleName).toList();

  private RandomUserDataGenerator() {
    // NO-OP
  }

  public static ViewingScope randomViewingScope() {
    return attempt(
            () -> ViewingScope.create(Set.of(randomCristinOrgId()), Set.of(randomCristinOrgId())))
        .orElseThrow();
  }

  /** A unit at an institution of its own, so that two ids never share an institution. */
  public static URI randomCristinOrgId() {
    return cristinOrgId(uniqueInstitutionNumber() + FAKER.numerify(".#.#.#"));
  }

  public static URI cristinOrgId(String organizationNumber) {
    return OrganizationIdentifier.fromValue(organizationNumber).toId(API_DOMAIN);
  }

  public static String uniqueInstitutionNumber() {
    return String.valueOf(NEXT_INSTITUTION_NUMBER.getAndIncrement());
  }

  /** A copy of the role as a stored user gets it, since some tests change the roles they use. */
  public static RoleDto definedRole(RoleName roleName) {
    return DEFINED_ROLES.stream()
        .filter(role -> role.getRoleName() == roleName)
        .findFirst()
        .map(role -> role.copy().build())
        .orElseThrow();
  }

  public static RoleName randomRoleName() {
    return DEFINED_ROLE_NAMES.get(randomInteger(DEFINED_ROLE_NAMES.size()));
  }

  public static RoleName randomRoleNameButNot(RoleName... roleNames) {
    var values = new ArrayList<>(DEFINED_ROLE_NAMES);
    values.removeAll(Arrays.asList(roleNames));
    return values.get(randomInteger(values.size()));
  }
}
