package no.unit.nva.useraccessservice.usercreation.person.cristin;

import static java.util.Objects.isNull;
import static java.util.function.Function.identity;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import no.unit.nva.customer.model.CustomerDto;
import no.unit.nva.customer.service.CustomerService;
import nva.commons.core.paths.UriWrapper;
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
  private static final char UNIT_SEPARATOR = '.';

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
            .map(CustomerDto::getCristinId)
            .filter(Objects::nonNull)
            .collect(
                Collectors.toMap(
                    CustomerOrganizations::institutionNumber,
                    identity(),
                    CustomerOrganizations::stableChoice));
    return new Snapshot(byInstitution, clock.instant());
  }

  private boolean isTooOld(Snapshot readSnapshot) {
    return Duration.between(readSnapshot.readAt(), clock.instant()).compareTo(maxAge) > 0;
  }

  private static String institutionNumber(URI organizationId) {
    var unitIdentifier = UriWrapper.fromUri(organizationId).getLastPathElement();
    var separatorIndex = unitIdentifier.indexOf(UNIT_SEPARATOR);
    return separatorIndex < 0 ? unitIdentifier : unitIdentifier.substring(0, separatorIndex);
  }

  /**
   * Two active customers should not share an institution. If they do, the lowest id wins, so that
   * every login makes the same choice until someone fixes the customers.
   */
  private static URI stableChoice(URI first, URI second) {
    var chosen = first.toString().compareTo(second.toString()) <= 0 ? first : second;
    LOGGER.warn(SHARED_INSTITUTION_MESSAGE, first, second, institutionNumber(first), chosen);
    return chosen;
  }

  record Snapshot(Map<String, URI> byInstitution, Instant readAt) {

    Optional<URI> forInstitution(String institutionNumber) {
      if (isNull(institutionNumber)) {
        return Optional.empty();
      }
      return Optional.ofNullable(byInstitution.get(institutionNumber));
    }
  }
}
