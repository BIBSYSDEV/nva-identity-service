package no.unit.nva.handlers;

import java.util.Set;
import no.unit.nva.useraccessservice.model.RoleName;
import nva.commons.core.JacocoGenerated;

public final class RestrictedRoles {

  public static final Set<RoleName> ROLES_REQUIRING_MANAGE_CUSTOMERS =
      Set.of(RoleName.APPLICATION_ADMIN, RoleName.CLINICAL_TRIAL_ADMIN);

  @JacocoGenerated
  private RestrictedRoles() {}
}
