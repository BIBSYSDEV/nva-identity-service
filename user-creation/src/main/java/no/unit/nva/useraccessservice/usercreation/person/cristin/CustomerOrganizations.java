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
 * The Cristin organization id of each customer, by the number of the Cristin institution it belongs
 * to: the first part of the id, as 185 for the University of Oslo, whose id ends in 185.90.0.0. The
 * ids are the customers' own, so none is built from a number. The list is read on first use and
 * again once it is older than {@link #MAX_AGE}, so a new or removed customer is seen within that
 * time.
 */
final class CustomerOrganizations {

  static final Duration MAX_AGE = Duration.ofMinutes(15);

  private static final Logger LOGGER = LoggerFactory.getLogger(CustomerOrganizations.class);
  private static final String SHARED_INSTITUTION_MESSAGE =
      "Customers {} and {} share Cristin institution {}, using {}";
  private static final String UNIT_SEPARATOR = "\\.";

  private final CustomerService customerService;
  private final Clock clock;
  private Snapshot snapshot;

  CustomerOrganizations(CustomerService customerService, Clock clock) {
    this.customerService = customerService;
    this.clock = clock;
  }

  Optional<URI> forInstitution(String institutionNumber) {
    if (isNull(institutionNumber)) {
      return Optional.empty();
    }
    return Optional.ofNullable(current().byInstitution().get(institutionNumber));
  }

  /** Reads the list now, whatever its age. */
  void read() {
    var byInstitution =
        customerService.getCustomers().stream()
            .map(CustomerDto::getCristinId)
            .filter(Objects::nonNull)
            .collect(
                Collectors.toMap(
                    CustomerOrganizations::institutionNumber,
                    identity(),
                    CustomerOrganizations::stableChoice));
    snapshot = new Snapshot(byInstitution, clock.instant());
  }

  private Snapshot current() {
    if (isNull(snapshot) || isTooOld(snapshot)) {
      read();
    }
    return snapshot;
  }

  private boolean isTooOld(Snapshot readSnapshot) {
    return Duration.between(readSnapshot.readAt(), clock.instant()).compareTo(MAX_AGE) > 0;
  }

  private static String institutionNumber(URI organizationId) {
    return UriWrapper.fromUri(organizationId).getLastPathElement().split(UNIT_SEPARATOR)[0];
  }

  /**
   * No two customers share an institution in any environment today. Should two do, the lowest id
   * wins, so that every login makes the same choice until someone fixes the customers.
   */
  private static URI stableChoice(URI first, URI second) {
    var chosen = first.toString().compareTo(second.toString()) <= 0 ? first : second;
    LOGGER.warn(SHARED_INSTITUTION_MESSAGE, first, second, institutionNumber(first), chosen);
    return chosen;
  }

  private record Snapshot(Map<String, URI> byInstitution, Instant readAt) {}
}
