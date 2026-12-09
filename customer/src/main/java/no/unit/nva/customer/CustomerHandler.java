package no.unit.nva.customer;

import static nva.commons.core.attempt.Try.attempt;

import java.net.URI;
import java.util.UUID;
import no.unit.nva.customer.exception.InputException;
import no.unit.nva.customer.model.CustomerDto;
import no.unit.nva.identifiers.OrganizationIdentifier;
import nva.commons.apigateway.ApiGatewayHandler;
import nva.commons.apigateway.RequestInfo;
import nva.commons.apigateway.exceptions.BadRequestException;
import nva.commons.core.Environment;
import nva.commons.core.attempt.Failure;

public abstract class CustomerHandler<I> extends ApiGatewayHandler<I, CustomerDto> {

  public static final String IDENTIFIER = "identifier";
  public static final String IDENTIFIER_IS_NOT_A_VALID_UUID = "Identifier is not a valid UUID: ";
  public static final String INVALID_CRISTIN_ID = "Invalid cristinId: ";

  protected CustomerHandler(Class<I> iclass, Environment environment) {
    super(iclass, environment);
  }

  protected UUID getIdentifier(RequestInfo requestInfo) throws InputException {
    String identifier = RequestUtils.getPathParameter(requestInfo, IDENTIFIER).orElse(null);
    return attempt(() -> UUID.fromString(identifier))
        .orElseThrow(fail -> handleIdentifierParsingError(identifier, fail));
  }

  protected void validateCristinId(URI cristinId) throws BadRequestException {
    attempt(() -> OrganizationIdentifier.fromUri(cristinId))
        .orElseThrow(fail ->
            new BadRequestException(
                INVALID_CRISTIN_ID + fail.getException().getMessage(), fail.getException()));
  }

  private InputException handleIdentifierParsingError(String identifier, Failure<UUID> fail) {
    return new InputException(IDENTIFIER_IS_NOT_A_VALID_UUID + identifier, fail.getException());
  }
}
