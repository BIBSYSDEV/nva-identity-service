package no.unit.nva.customer.validator;

import static java.util.Objects.nonNull;
import static nva.commons.core.attempt.Try.attempt;

import java.net.URI;
import java.util.List;
import java.util.Optional;
import no.unit.nva.customer.model.CustomerDto;
import no.unit.nva.identifiers.OrganizationIdentifier;
import nva.commons.apigateway.exceptions.ConflictException;

/**
 * Refuses a Cristin id that another customer has, and a second active customer at a Cristin
 * institution, since logins match people to customers by institution.
 */
public final class CustomerConflictValidator {

  private CustomerConflictValidator() {}

  public static void validate(CustomerDto customer, List<CustomerDto> otherCustomers)
      throws ConflictException {
    refuseSameCristinId(customer.getCristinId(), otherCustomers);
    if (customer.isActive()) {
      refuseSecondActiveCustomerAtInstitution(customer.getCristinId(), otherCustomers);
    }
  }

  private static void refuseSameCristinId(URI cristinId, List<CustomerDto> otherCustomers)
      throws ConflictException {
    var isTaken =
        nonNull(cristinId)
            && otherCustomers.stream().map(CustomerDto::getCristinId).anyMatch(cristinId::equals);
    if (isTaken) {
      throw new ConflictException(
          String.format("Customer with Institution ID %s already exists.", cristinId));
    }
  }

  private static void refuseSecondActiveCustomerAtInstitution(
      URI cristinId, List<CustomerDto> otherCustomers) throws ConflictException {
    var institutionNumber = institutionNumber(cristinId);
    var activeCustomer =
        otherCustomers.stream()
            .filter(CustomerDto::isActive)
            .filter(other ->
                institutionNumber.isPresent()
                    && institutionNumber.equals(institutionNumber(other.getCristinId())))
            .findFirst();
    if (activeCustomer.isPresent()) {
      throw new ConflictException(
          String.format(
              "Cristin institution %s already has an active customer: %s",
              institutionNumber.get(), activeCustomer.get().getId()));
    }
  }

  /** Empty when the id is missing or is not a Cristin organization id. */
  private static Optional<String> institutionNumber(URI cristinId) {
    return attempt(() -> OrganizationIdentifier.fromUri(cristinId))
        .toOptional()
        .map(OrganizationIdentifier::institutionNumber);
  }
}
