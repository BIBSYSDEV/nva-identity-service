package no.unit.nva.customer.validator;

import java.net.URI;
import java.util.List;
import no.unit.nva.customer.model.CustomerDto;
import no.unit.nva.identifiers.OrganizationIdentifier;
import nva.commons.apigateway.exceptions.ConflictException;

/**
 * Refuses a Cristin id that another customer has, and a second active customer at a Cristin
 * institution, since logins match people to customers by institution.
 */
public final class CustomerConflictValidator {

  private CustomerConflictValidator() {}

  /**
   * Checks a customer that is about to be stored against every other customer.
   *
   * @throws IllegalArgumentException when the customer, or another active customer, has a Cristin
   *     id that is not a Cristin organization id
   */
  public static void validate(CustomerDto customer, List<CustomerDto> otherCustomers)
      throws ConflictException {
    var institutionNumber = institutionNumber(customer);
    refuseSameCristinId(customer.getCristinId(), otherCustomers);
    if (customer.isActive()) {
      refuseSecondActiveCustomerAtInstitution(institutionNumber, otherCustomers);
    }
  }

  private static void refuseSameCristinId(URI cristinId, List<CustomerDto> otherCustomers)
      throws ConflictException {
    var isTaken =
        otherCustomers.stream().map(CustomerDto::getCristinId).anyMatch(cristinId::equals);
    if (isTaken) {
      throw new ConflictException(
          String.format("Customer with Institution ID %s already exists.", cristinId));
    }
  }

  private static void refuseSecondActiveCustomerAtInstitution(
      String institutionNumber, List<CustomerDto> otherCustomers) throws ConflictException {
    var activeCustomer =
        otherCustomers.stream()
            .filter(CustomerDto::isActive)
            .filter(other -> institutionNumber.equals(institutionNumber(other)))
            .findFirst();
    if (activeCustomer.isPresent()) {
      throw new ConflictException(
          String.format(
              "Cristin institution %s already has an active customer: %s",
              institutionNumber, activeCustomer.get().getId()));
    }
  }

  private static String institutionNumber(CustomerDto customer) {
    return OrganizationIdentifier.fromUri(customer.getCristinId()).institutionNumber();
  }
}
