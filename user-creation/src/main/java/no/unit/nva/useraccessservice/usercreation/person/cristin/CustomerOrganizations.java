package no.unit.nva.useraccessservice.usercreation.person.cristin;

import static java.util.Objects.isNull;
import static nva.commons.core.attempt.Try.attempt;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import no.unit.nva.customer.model.CustomerDto;
import no.unit.nva.customer.service.CustomerService;
import no.unit.nva.identifiers.OrganizationIdentifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Maps a Cristin institution number to the active customer registered under it, from a customer
 * list kept in memory.
 *
 * <ul>
 *   <li>The number is the first part of the customer's Cristin id, as 185 in {@code 185.90.0.0}.
 *   <li>It answers with the customer's own id, since a top unit need not end in {@code .0.0.0}.
 *   <li>The list is read on first use and again once it is older than the max age.
 * </ul>
 */
final class CustomerOrganizations {

  private static final Logger LOGGER = LoggerFactory.getLogger(CustomerOrganizations.class);
  private static final String SHARED_INSTITUTION_MESSAGE =
      "Customers {} and {} share Cristin institution {}, using {}";
  private static final String INVALID_CRISTIN_ID_MESSAGE =
      "Customer {} has Cristin id {}, which is not an organization id; leaving it out";
  private static final Comparator<CustomerDto> ESTABLISHED_FIRST =
      Comparator.comparing(
              CustomerOrganizations::createdDate, Comparator.nullsLast(Comparator.naturalOrder()))
          .thenComparing(CustomerOrganizations::cristinIdText);

  private final CustomerService customerService;
  private final Clock clock;
  private final Duration maxAge;
  private Snapshot snapshot;

  CustomerOrganizations(CustomerService customerService, Clock clock, Duration maxAge) {
    this.customerService = customerService;
    this.clock = clock;
    this.maxAge = maxAge;
  }

  /** Take one snapshot per person, so that all of the person's affiliations meet the same list. */
  Snapshot current() {
    if (isNull(snapshot) || isTooOld(snapshot)) {
      snapshot = read();
    }
    return snapshot;
  }

  private Snapshot read() {
    var byInstitution =
        customerService.getCustomers().stream()
            .filter(CustomerDto::isActive)
            .flatMap(customer ->
                institutionNumber(customer).map(number -> Map.entry(number, customer)).stream())
            .collect(
                Collectors.toMap(
                    Map.Entry::getKey,
                    Map.Entry::getValue,
                    CustomerOrganizations::establishedChoice));
    return new Snapshot(byInstitution, clock.instant());
  }

  private boolean isTooOld(Snapshot readSnapshot) {
    return Duration.between(readSnapshot.readAt(), clock.instant()).compareTo(maxAge) > 0;
  }

  /** Empty, with a warning, for a customer whose Cristin id is not an organization id. */
  private static Optional<String> institutionNumber(CustomerDto customer) {
    return attempt(() -> institutionNumber(customer.getCristinId()))
        .toOptional(failure ->
            LOGGER.warn(INVALID_CRISTIN_ID_MESSAGE, customer.getId(), customer.getCristinId()));
  }

  private static String institutionNumber(URI organizationId) {
    return OrganizationIdentifier.fromUri(organizationId).institutionNumber();
  }

  /**
   * Two active customers should not share an institution. If they do, the one created first wins,
   * so that a customer registered by mistake cannot take over an established one. A customer
   * without a created date counts as the newest, and the lowest id settles a tie.
   */
  private static CustomerDto establishedChoice(CustomerDto first, CustomerDto second) {
    var chosen = ESTABLISHED_FIRST.compare(first, second) <= 0 ? first : second;
    LOGGER.warn(
        SHARED_INSTITUTION_MESSAGE,
        first.getCristinId(),
        second.getCristinId(),
        institutionNumber(first.getCristinId()),
        chosen.getCristinId());
    return chosen;
  }

  private static Instant createdDate(CustomerDto customer) {
    var createdDate = customer.getCreatedDate();
    return isNull(createdDate) ? null : Instant.parse(createdDate);
  }

  private static String cristinIdText(CustomerDto customer) {
    return customer.getCristinId().toString();
  }

  record Snapshot(Map<String, CustomerDto> byInstitution, Instant readAt) {

    Optional<URI> forInstitution(String institutionNumber) {
      if (isNull(institutionNumber)) {
        return Optional.empty();
      }
      return Optional.ofNullable(byInstitution.get(institutionNumber))
          .map(CustomerDto::getCristinId);
    }
  }
}
