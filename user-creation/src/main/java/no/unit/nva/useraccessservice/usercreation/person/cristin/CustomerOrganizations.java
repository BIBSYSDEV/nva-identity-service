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
 * The Cristin organization id of each active customer, by the number of the Cristin institution it
 * belongs to: the first part of the id, as 185 for the University of Oslo, whose id ends in
 * 185.90.0.0. The ids are the customers' own, so none is built from a number. The list is read on
 * first use and again once it is older than the max age the caller chooses, so a new, removed,
 * deactivated or reactivated customer is seen within that time.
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

  /** The list as it is now, so that one snapshot serves all of a person's affiliations. */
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
   * No two active customers share an institution in any environment today. Should two do, the
   * lowest id wins, so that every login makes the same choice until someone fixes the customers.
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
