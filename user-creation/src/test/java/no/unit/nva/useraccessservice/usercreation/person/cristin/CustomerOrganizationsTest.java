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

class CustomerOrganizationsTest {

  private static final String ORGANIZATIONS = "https://api.example.org/cristin/organization/";
  private static final URI UNIVERSITY_OF_OSLO = URI.create(ORGANIZATIONS + "185.90.0.0");
  private static final URI UNIVERSITY_OF_BERGEN = URI.create(ORGANIZATIONS + "184.0.0.0");
  private static final URI SIKT = URI.create(ORGANIZATIONS + "20754.0.0.0");
  private static final Instant START = Instant.parse("2026-11-30T12:00:00Z");
  private static final Duration A_LITTLE = Duration.ofMinutes(1);

  private CustomerService customerService;
  private Clock clock;
  private CustomerOrganizations customerOrganizations;

  @BeforeEach
  void setUp() {
    customerService = mock(CustomerService.class);
    clock = mock(Clock.class);
    when(clock.instant()).thenReturn(START);
    customerOrganizations = new CustomerOrganizations(customerService, clock);
  }

  @Test
  void shouldFindTheCustomersOwnIdByTheInstitutionNumber() {
    customersAre(UNIVERSITY_OF_OSLO, UNIVERSITY_OF_BERGEN);

    assertThat(customerOrganizations.forInstitution("185")).contains(UNIVERSITY_OF_OSLO);
    assertThat(customerOrganizations.forInstitution("184")).contains(UNIVERSITY_OF_BERGEN);
  }

  @Test
  void shouldFindNothingForAnInstitutionWithoutACustomer() {
    when(customerService.getCustomers())
        .thenReturn(List.of(customer(UNIVERSITY_OF_BERGEN), CustomerDto.builder().build()));

    assertThat(customerOrganizations.forInstitution("189")).isEmpty();
    assertThat(customerOrganizations.forInstitution(null)).isEmpty();
  }

  @Test
  void shouldReadTheListOnceWhileItIsYoungerThanItsMaxAge() {
    customersAre(UNIVERSITY_OF_BERGEN);

    customerOrganizations.forInstitution("184");
    when(clock.instant()).thenReturn(START.plus(CustomerOrganizations.MAX_AGE));
    customerOrganizations.forInstitution("184");

    verify(customerService, times(1)).getCustomers();
  }

  @Test
  void shouldSeeANewCustomerOnceTheListIsOlderThanItsMaxAge() {
    when(customerService.getCustomers())
        .thenReturn(List.of(customer(UNIVERSITY_OF_BERGEN)))
        .thenReturn(List.of(customer(UNIVERSITY_OF_BERGEN), customer(SIKT)));

    assertThat(customerOrganizations.forInstitution("20754")).isEmpty();
    when(clock.instant()).thenReturn(START.plus(CustomerOrganizations.MAX_AGE).plus(A_LITTLE));

    assertThat(customerOrganizations.forInstitution("20754")).contains(SIKT);
  }

  @Test
  void shouldReadTheListAgainWhenAskedToWhateverItsAge() {
    customersAre(UNIVERSITY_OF_BERGEN);

    customerOrganizations.read();
    customerOrganizations.forInstitution("184");
    customerOrganizations.read();

    verify(customerService, times(2)).getCustomers();
  }

  @Test
  void shouldChooseTheLowestIdAndWarnWhenTwoCustomersShareAnInstitution() {
    var logRecorder = LogRecorder.forRoot(CustomerOrganizationsTest.class);
    var alsoUniversityOfOslo = URI.create(ORGANIZATIONS + "185.0.0.0");
    customersAre(UNIVERSITY_OF_OSLO, alsoUniversityOfOslo);

    assertThat(customerOrganizations.forInstitution("185")).contains(alsoUniversityOfOslo);
    assertThat(logRecorder.asString()).contains("share Cristin institution 185");
  }

  private void customersAre(URI... organizationIds) {
    when(customerService.getCustomers())
        .thenReturn(
            List.of(organizationIds).stream().map(CustomerOrganizationsTest::customer).toList());
  }

  private static CustomerDto customer(URI organizationId) {
    return CustomerDto.builder().withCristinId(organizationId).build();
  }
}
