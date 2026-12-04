package no.unit.nva;

import static no.unit.nva.testutils.RandomDataGenerator.FAKER;
import static no.unit.nva.testutils.RandomDataGenerator.randomInteger;
import static no.unit.nva.useraccessservice.constants.ServiceConstants.API_DOMAIN;
import static nva.commons.core.attempt.Try.attempt;

import java.net.URI;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import no.unit.nva.identifiers.OrganizationIdentifier;
import no.unit.nva.useraccessservice.model.RoleName;
import no.unit.nva.useraccessservice.model.ViewingScope;

public final class RandomUserDataGenerator {

  /** Starts above every institution number the tests write out, such as 185 and 20754. */
  private static final AtomicInteger NEXT_INSTITUTION_NUMBER = new AtomicInteger(100_000);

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
    var organizationNumber = uniqueInstitutionNumber() + FAKER.numerify(".#.#.#");
    return OrganizationIdentifier.fromValue(organizationNumber).toId(API_DOMAIN);
  }

  public static String uniqueInstitutionNumber() {
    return String.valueOf(NEXT_INSTITUTION_NUMBER.getAndIncrement());
  }

  public static RoleName randomRoleName() {
    return RoleName.values()[randomInteger(RoleName.values().length)];
  }

  public static RoleName randomRoleNameButNot(RoleName... roleNames) {
    var values = new ArrayList<>(Arrays.asList(RoleName.values()));
    values.removeAll(Arrays.asList(roleNames));
    return values.get(randomInteger(values.size()));
  }
}
