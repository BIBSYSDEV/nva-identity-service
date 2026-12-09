package no.unit.nva.useraccessservice.usercreation.person.cristin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import no.unit.nva.customer.model.CustomerDto;
import no.unit.nva.customer.service.CustomerService;
import nva.commons.logutils.LogRecorder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class CustomerOrganizationsTest {

  private static final String ORGANIZATIONS = "https://api.example.org/cristin/organization/";
  private static final URI UNIVERSITY_OF_OSLO = URI.create(ORGANIZATIONS + "185.90.0.0");
  private static final URI ALSO_UNIVERSITY_OF_OSLO = URI.create(ORGANIZATIONS + "185.0.0.0");
  private static final URI UNIVERSITY_OF_BERGEN = URI.create(ORGANIZATIONS + "184.0.0.0");
  private static final URI SIKT = URI.create(ORGANIZATIONS + "20754.0.0.0");
  private static final Instant START = Instant.parse("2026-11-30T12:00:00Z");
  private static final Duration MAX_AGE = Duration.ofMinutes(15);
  private static final Duration A_LITTLE = Duration.ofMillis(1);

  private CustomerService customerService;
  private Clock clock;
  private CustomerOrganizations customerOrganizations;

  @BeforeEach
  void setUp() {
    customerService = mock(CustomerService.class);
    clock = mock(Clock.class);
    when(clock.instant()).thenReturn(START);
    customerOrganizations = new CustomerOrganizations(customerService, clock, MAX_AGE);
  }

  @Test
  void shouldFindTheCustomersOwnIdByTheInstitutionNumber() {
    customersAre(UNIVERSITY_OF_OSLO, UNIVERSITY_OF_BERGEN);

    var customers = customerOrganizations.current();

    assertThat(customers.forInstitution("185")).contains(UNIVERSITY_OF_OSLO);
    assertThat(customers.forInstitution("184")).contains(UNIVERSITY_OF_BERGEN);
  }

  @Test
  void shouldFindNothingForAnInstitutionWithoutACustomer() {
    when(customerService.getCustomers())
        .thenReturn(List.of(customer(UNIVERSITY_OF_BERGEN), CustomerDto.builder().build()));

    var customers = customerOrganizations.current();

    assertThat(customers.forInstitution("189")).isEmpty();
    assertThat(customers.forInstitution(null)).isEmpty();
  }

  @Test
  void shouldReadTheListOnceWhileItIsNoOlderThanItsMaxAge() {
    customersAre(UNIVERSITY_OF_BERGEN);

    customerOrganizations.current();
    when(clock.instant()).thenReturn(START.plus(MAX_AGE));
    customerOrganizations.current();

    verify(customerService, times(1)).getCustomers();
  }

  @Test
  void shouldSeeANewCustomerOnceTheListIsOlderThanItsMaxAge() {
    when(customerService.getCustomers())
        .thenReturn(List.of(customer(UNIVERSITY_OF_BERGEN)))
        .thenReturn(List.of(customer(UNIVERSITY_OF_BERGEN), customer(SIKT)));

    assertThat(customerOrganizations.current().forInstitution("20754")).isEmpty();
    when(clock.instant()).thenReturn(START.plus(MAX_AGE).plus(A_LITTLE));

    assertThat(customerOrganizations.current().forInstitution("20754")).contains(SIKT);
  }

  @Test
  void shouldReadTheListAtEveryLaterLookupWithoutAMaxAge() {
    customersAre(UNIVERSITY_OF_BERGEN);
    var everyTime = new CustomerOrganizations(customerService, clock, Duration.ZERO);

    everyTime.current();
    when(clock.instant()).thenReturn(START.plus(A_LITTLE));
    everyTime.current();

    verify(customerService, times(2)).getCustomers();
  }

  @Test
  void shouldChooseTheCustomerCreatedFirstAndWarnWhenTwoCustomersShareAnInstitution() {
    var logRecorder = LogRecorder.forRoot(CustomerOrganizationsTest.class);
    when(customerService.getCustomers())
        .thenReturn(
            List.of(
                customerCreatedAt(ALSO_UNIVERSITY_OF_OSLO, START),
                customerCreatedAt(UNIVERSITY_OF_OSLO, START.minus(Duration.ofDays(365)))));

    assertThat(customerOrganizations.current().forInstitution("185")).contains(UNIVERSITY_OF_OSLO);
    assertThat(logRecorder.asString())
        .contains(
            "share a Cristin institution",
            ALSO_UNIVERSITY_OF_OSLO.toString(),
            UNIVERSITY_OF_OSLO.toString());
  }

  @Test
  void shouldLetACustomerWithoutCreatedDateLoseToOneWithIt() {
    when(customerService.getCustomers())
        .thenReturn(
            List.of(
                customer(ALSO_UNIVERSITY_OF_OSLO), customerCreatedAt(UNIVERSITY_OF_OSLO, START)));

    assertThat(customerOrganizations.current().forInstitution("185")).contains(UNIVERSITY_OF_OSLO);
  }

  @Test
  void shouldChooseTheLowestIdWhenNeitherSharingCustomerHasACreatedDate() {
    customersAre(UNIVERSITY_OF_OSLO, ALSO_UNIVERSITY_OF_OSLO);

    assertThat(customerOrganizations.current().forInstitution("185"))
        .contains(ALSO_UNIVERSITY_OF_OSLO);
  }

  @Test
  void shouldLeaveOutAndWarnAboutACustomerWhoseCristinIdIsNotAnOrganizationId() {
    var logRecorder = LogRecorder.forRoot(CustomerOrganizationsTest.class);
    var idWithoutPath = URI.create("https://api.example.org");
    customersAre(idWithoutPath, UNIVERSITY_OF_BERGEN);

    var customers = customerOrganizations.current();

    assertThat(customers.forInstitution("184")).contains(UNIVERSITY_OF_BERGEN);
    assertThat(logRecorder.asString()).contains(idWithoutPath.toString(), "not an organization ID");
  }

  @Test
  void shouldLeaveOutAnInactiveCustomer() {
    when(customerService.getCustomers())
        .thenReturn(List.of(customer(UNIVERSITY_OF_BERGEN), inactiveCustomer(SIKT)));

    var customers = customerOrganizations.current();

    assertThat(customers.forInstitution("184")).contains(UNIVERSITY_OF_BERGEN);
    assertThat(customers.forInstitution("20754")).isEmpty();
  }

  @ParameterizedTest
  @CsvSource({"185.90.0.0, 185.0.0.0", "185.0.0.0, 185.90.0.0"})
  void shouldChooseTheActiveCustomerWhenAnInactiveOneSharesItsInstitution(
      String activeUnit, String inactiveUnit) {
    var active = URI.create(ORGANIZATIONS + activeUnit);
    when(customerService.getCustomers())
        .thenReturn(
            List.of(customer(active), inactiveCustomer(URI.create(ORGANIZATIONS + inactiveUnit))));

    assertThat(customerOrganizations.current().forInstitution("185")).contains(active);
  }

  private void customersAre(URI... organizationIds) {
    when(customerService.getCustomers())
        .thenReturn(
            List.of(organizationIds).stream().map(CustomerOrganizationsTest::customer).toList());
  }

  private static CustomerDto customer(URI organizationId) {
    return CustomerDto.builder().withCristinId(organizationId).build();
  }

  private static CustomerDto customerCreatedAt(URI organizationId, Instant createdDate) {
    return CustomerDto.builder().withCristinId(organizationId).withCreatedDate(createdDate).build();
  }

  private static CustomerDto inactiveCustomer(URI organizationId) {
    return CustomerDto.builder()
        .withCristinId(organizationId)
        .withInactiveFrom(Instant.now().minus(Duration.ofDays(1)))
        .build();
  }
}
