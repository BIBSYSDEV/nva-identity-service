package no.unit.nva.database;

import static no.unit.nva.testutils.RandomDataGenerator.randomString;

import no.unit.nva.RandomUserDataGenerator;
import no.unit.nva.useraccessservice.exceptions.InvalidEntryInternalException;
import no.unit.nva.useraccessservice.model.RoleDto;
import no.unit.nva.useraccessservice.model.RoleName;
import no.unit.nva.useraccessservice.model.UserDto;

public final class EntityUtils {

  public static RoleDto createRole(RoleName roleName) throws InvalidEntryInternalException {
    return RandomUserDataGenerator.definedRole(roleName);
  }

  public static UserDto createUser() {
    return UserDto.newBuilder().withUsername(randomString()).build();
  }

  public static RoleName randomRoleName() {
    return RandomUserDataGenerator.randomRoleName();
  }
}
