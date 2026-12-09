package no.unit.nva.customer.validator;

import static java.util.Collections.emptyList;
import static no.unit.nva.customer.testing.CustomerDataGenerator.cristinOrgId;
import static no.unit.nva.customer.validator.CustomerConflictValidator.CUSTOMER_ALREADY_EXISTS_MESSAGE;
import static no.unit.nva.testutils.RandomDataGenerator.randomUri;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import no.unit.nva.customer.model.CustomerDto;
import nva.commons.apigateway.exceptions.ConflictException;
import nva.commons.logutils.LogRecorder;
import org.junit.jupiter.api.Test;

class CustomerConflictValidatorTest {

  private static final long ONE_MINUTE_IN_SECONDS = 60L;
  private static final String INSTITUTION_NUMBER = "185";
  private static final String ORGANIZATION_AT_INSTITUTION = INSTITUTION_NUMBER + ".0.0.0";
  private static final String OTHER_ORGANIZATION_AT_INSTITUTION = INSTITUTION_NUMBER + ".90.0.0";
  private static final String ORGANIZATION_AT_OTHER_INSTITUTION = "194.0.0.0";

  @Test
  void shouldAcceptCustomerWhenThereAreNoOtherCustomers() {
    var customer = activeCustomerAt(ORGANIZATION_AT_INSTITUTION);

    assertDoesNotThrow(() -> CustomerConflictValidator.validate(customer, emptyList()));
  }

  @Test
  void shouldAcceptActiveCustomerWhenActiveCustomerIsAtAnotherInstitution() {
    var customer = activeCustomerAt(ORGANIZATION_AT_INSTITUTION);
    var otherCustomers = List.of(activeCustomerAt(ORGANIZATION_AT_OTHER_INSTITUTION));

    assertDoesNotThrow(() -> CustomerConflictValidator.validate(customer, otherCustomers));
  }

  @Test
  void shouldRefuseActiveCustomerAtInstitutionThatHasActiveCustomer() {
    var logRecorder = LogRecorder.forClass(CustomerConflictValidator.class);
    var customer = activeCustomerAt(ORGANIZATION_AT_INSTITUTION);
    var activeCustomerAtSameInstitution = activeCustomerAt(OTHER_ORGANIZATION_AT_INSTITUTION);
    var otherCustomers = List.of(activeCustomerAtSameInstitution);

    var exception =
        assertThrows(
            ConflictException.class,
            () -> CustomerConflictValidator.validate(customer, otherCustomers));

    assertEquals(CUSTOMER_ALREADY_EXISTS_MESSAGE, exception.getMessage());
    var errorLog = logRecorder.asString();
    assertTrue(errorLog.contains("Cristin institution " + INSTITUTION_NUMBER + " "));
    assertTrue(errorLog.contains(activeCustomerAtSameInstitution.getId().toString()));
  }

  @Test
  void shouldRefuseActiveCustomerAtInstitutionWhoseCustomerBecomesInactiveInTheFuture() {
    var customer = activeCustomerAt(ORGANIZATION_AT_INSTITUTION);
    var oneMinuteFromNow = Instant.now().plusSeconds(ONE_MINUTE_IN_SECONDS);
    var otherCustomers = List.of(customerAt(OTHER_ORGANIZATION_AT_INSTITUTION, oneMinuteFromNow));

    assertThrows(
        ConflictException.class,
        () -> CustomerConflictValidator.validate(customer, otherCustomers));
  }

  @Test
  void shouldAcceptActiveCustomerAtInstitutionWhoseCustomerIsInactive() {
    var customer = activeCustomerAt(ORGANIZATION_AT_INSTITUTION);
    var otherCustomers = List.of(inactiveCustomerAt(OTHER_ORGANIZATION_AT_INSTITUTION));

    assertDoesNotThrow(() -> CustomerConflictValidator.validate(customer, otherCustomers));
  }

  @Test
  void shouldAcceptInactiveCustomerAtInstitutionThatHasActiveCustomer() {
    var customer = inactiveCustomerAt(ORGANIZATION_AT_INSTITUTION);
    var otherCustomers = List.of(activeCustomerAt(OTHER_ORGANIZATION_AT_INSTITUTION));

    assertDoesNotThrow(() -> CustomerConflictValidator.validate(customer, otherCustomers));
  }

  @Test
  void shouldRefuseCristinIdOfAnotherCustomerEvenWhenBothAreInactive() {
    var logRecorder = LogRecorder.forClass(CustomerConflictValidator.class);
    var customer = inactiveCustomerAt(ORGANIZATION_AT_INSTITUTION);
    var otherCustomers = List.of(inactiveCustomerAt(ORGANIZATION_AT_INSTITUTION));

    var exception =
        assertThrows(
            ConflictException.class,
            () -> CustomerConflictValidator.validate(customer, otherCustomers));

    assertEquals(CUSTOMER_ALREADY_EXISTS_MESSAGE, exception.getMessage());
    assertTrue(logRecorder.asString().contains(customer.getCristinId().toString()));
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
    var customer = activeCustomerAt(ORGANIZATION_AT_INSTITUTION);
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
