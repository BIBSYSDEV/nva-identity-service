package no.unit.nva.customer.validator;

import static java.util.Collections.emptyList;
import static no.unit.nva.customer.testing.CustomerDataGenerator.cristinOrgId;
import static no.unit.nva.testutils.RandomDataGenerator.randomUri;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import no.unit.nva.customer.model.CustomerDto;
import nva.commons.apigateway.exceptions.ConflictException;
import org.junit.jupiter.api.Test;

class CustomerConflictValidatorTest {

  private static final long ONE_MINUTE_IN_SECONDS = 60L;

  @Test
  void shouldAcceptCustomerWhenThereAreNoOtherCustomers() {
    var customer = activeCustomerAt("185.90.0.0");

    assertDoesNotThrow(() -> CustomerConflictValidator.validate(customer, emptyList()));
  }

  @Test
  void shouldAcceptActiveCustomerWhenActiveCustomerIsAtAnotherInstitution() {
    var customer = activeCustomerAt("185.90.0.0");
    var otherCustomers = List.of(activeCustomerAt("194.0.0.0"));

    assertDoesNotThrow(() -> CustomerConflictValidator.validate(customer, otherCustomers));
  }

  @Test
  void shouldRefuseActiveCustomerAtInstitutionThatHasActiveCustomer() {
    var customer = activeCustomerAt("185.0.0.0");
    var activeCustomerAtSameInstitution = activeCustomerAt("185.90.0.0");
    var otherCustomers = List.of(activeCustomerAtSameInstitution);

    var exception =
        assertThrows(
            ConflictException.class,
            () -> CustomerConflictValidator.validate(customer, otherCustomers));

    assertTrue(exception.getMessage().contains("Cristin institution 185 "));
    assertTrue(exception.getMessage().contains(activeCustomerAtSameInstitution.getId().toString()));
  }

  @Test
  void shouldRefuseActiveCustomerAtInstitutionWhoseCustomerBecomesInactiveInTheFuture() {
    var customer = activeCustomerAt("185.0.0.0");
    var oneMinuteFromNow = Instant.now().plusSeconds(ONE_MINUTE_IN_SECONDS);
    var otherCustomers = List.of(customerAt("185.90.0.0", oneMinuteFromNow));

    assertThrows(
        ConflictException.class,
        () -> CustomerConflictValidator.validate(customer, otherCustomers));
  }

  @Test
  void shouldAcceptActiveCustomerAtInstitutionWhoseCustomerIsInactive() {
    var customer = activeCustomerAt("185.0.0.0");
    var otherCustomers = List.of(inactiveCustomerAt("185.90.0.0"));

    assertDoesNotThrow(() -> CustomerConflictValidator.validate(customer, otherCustomers));
  }

  @Test
  void shouldAcceptInactiveCustomerAtInstitutionThatHasActiveCustomer() {
    var customer = inactiveCustomerAt("185.0.0.0");
    var otherCustomers = List.of(activeCustomerAt("185.90.0.0"));

    assertDoesNotThrow(() -> CustomerConflictValidator.validate(customer, otherCustomers));
  }

  @Test
  void shouldRefuseCristinIdOfAnotherCustomerEvenWhenBothAreInactive() {
    var customer = inactiveCustomerAt("185.90.0.0");
    var otherCustomers = List.of(inactiveCustomerAt("185.90.0.0"));

    assertThrows(
        ConflictException.class,
        () -> CustomerConflictValidator.validate(customer, otherCustomers));
  }

  @Test
  void shouldRefuseInactiveCustomerWhoseCristinIdIsNotOrganizationId() {
    var customer = customerWithCristinId(randomUri(), oneMinuteAgo());

    assertThrows(
        IllegalArgumentException.class,
        () -> CustomerConflictValidator.validate(customer, emptyList()));
  }

  @Test
  void shouldRefuseCustomerWithoutCristinId() {
    var customer = customerWithCristinId(null, null);

    assertThrows(
        IllegalArgumentException.class,
        () -> CustomerConflictValidator.validate(customer, emptyList()));
  }

  @Test
  void shouldRefuseActiveCustomerWhileAnotherActiveCustomerHasInvalidCristinId() {
    var customer = activeCustomerAt("185.90.0.0");
    var otherCustomers = List.of(customerWithCristinId(randomUri(), null));

    assertThrows(
        IllegalArgumentException.class,
        () -> CustomerConflictValidator.validate(customer, otherCustomers));
  }

  private static CustomerDto activeCustomerAt(String organizationNumber) {
    return customerAt(organizationNumber, null);
  }

  private static CustomerDto inactiveCustomerAt(String organizationNumber) {
    return customerAt(organizationNumber, oneMinuteAgo());
  }

  private static CustomerDto customerAt(String organizationNumber, Instant inactiveFrom) {
    return customerWithCristinId(cristinOrgId(organizationNumber), inactiveFrom);
  }

  private static CustomerDto customerWithCristinId(URI cristinId, Instant inactiveFrom) {
    return CustomerDto.builder()
        .withIdentifier(UUID.randomUUID())
        .withCristinId(cristinId)
        .withInactiveFrom(inactiveFrom)
        .build();
  }

  private static Instant oneMinuteAgo() {
    return Instant.now().minusSeconds(ONE_MINUTE_IN_SECONDS);
  }
}
