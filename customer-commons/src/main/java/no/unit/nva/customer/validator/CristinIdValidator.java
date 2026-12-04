package no.unit.nva.customer.validator;

import static nva.commons.core.attempt.Try.attempt;

import java.net.URI;
import java.util.Optional;
import no.unit.nva.identifiers.OrganizationIdentifier;
import nva.commons.apigateway.exceptions.BadRequestException;

public final class CristinIdValidator {

  public static final String INVALID_CRISTIN_ID_MESSAGE =
      "cristinId must be a Cristin organization id of four numbers, such as "
          + "https://api.nva.unit.no/cristin/organization/185.90.0.0";

  private CristinIdValidator() {}

  public static void validate(URI cristinId) throws BadRequestException {
    if (institutionNumber(cristinId).isEmpty()) {
      throw new BadRequestException(INVALID_CRISTIN_ID_MESSAGE);
    }
  }

  /**
   * The Cristin institution a customer belongs to, as 185 for 185.90.0.0, or empty when the id is
   * missing or is not a Cristin organization id.
   */
  public static Optional<String> institutionNumber(URI cristinId) {
    return attempt(() -> OrganizationIdentifier.fromUri(cristinId))
        .toOptional()
        .map(OrganizationIdentifier::institutionNumber);
  }
}
