package no.unit.nva.cognito.inbound;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import no.unit.nva.customer.service.CustomerService;
import no.unit.nva.database.IdentityService;
import no.unit.nva.useraccessservice.usercreation.person.PersonRegistry;
import nva.commons.apigateway.exceptions.NotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Warms up the clients a login uses while the Lambda initializes before any login arrives, with
 * provisioned concurrency or SnapStart, so that the first login on an instance does not pay for
 * loading and compiling their code. It calls the root of the Cristin API, and looks up a link, a
 * customer and users by made-up keys that match nothing, so it reads no one's data and writes
 * nothing. An instance initialized on demand skips it, since a login is already waiting for that
 * init. A step that fails is logged and skipped, so priming never fails the init.
 */
final class ClientPriming {

  static final String INITIALIZATION_TYPE_VARIABLE = "AWS_LAMBDA_INITIALIZATION_TYPE";

  private static final Logger LOGGER = LoggerFactory.getLogger(ClientPriming.class);
  private static final String PROVISIONED_CONCURRENCY = "provisioned-concurrency";
  private static final String SNAP_START = "snap-start";
  private static final String PRIMING_SUMMARY_MESSAGE = "Priming during {} init: {}";
  private static final String STEP_FAILED_MESSAGE = "Priming the {} failed, continuing without it";
  private static final String UNUSED_USERNAME = "client-priming";
  private static final URI UNUSED_CRISTIN_ID = URI.create("https://example.org/client-priming");

  private final PersonRegistry personRegistry;
  private final IdentityService identityService;
  private final CustomerService customerService;
  private final Clock clock;

  ClientPriming(
      PersonRegistry personRegistry,
      IdentityService identityService,
      CustomerService customerService,
      Clock clock) {
    this.personRegistry = personRegistry;
    this.identityService = identityService;
    this.customerService = customerService;
    this.clock = clock;
  }

  /** The initialization type is the value Lambda sets in {@link #INITIALIZATION_TYPE_VARIABLE}. */
  void primeFor(String initializationType) {
    if (!isInitializedAheadOfCalls(initializationType)) {
      return;
    }
    var outcomes = new LinkedHashMap<String, String>();
    runTimed("person registry", personRegistry::prime, outcomes);
    runTimed("link table", () -> identityService.fetchLink(UNUSED_USERNAME), outcomes);
    runTimed("customer table", this::lookUpUnusedCustomer, outcomes);
    runTimed("user table", () -> identityService.getUsersByCristinId(UNUSED_CRISTIN_ID), outcomes);
    LOGGER.info(PRIMING_SUMMARY_MESSAGE, initializationType, outcomes);
  }

  private static boolean isInitializedAheadOfCalls(String initializationType) {
    return PROVISIONED_CONCURRENCY.equals(initializationType)
        || SNAP_START.equals(initializationType);
  }

  private void runTimed(String step, Runnable action, Map<String, String> outcomes) {
    var start = clock.instant();
    try {
      action.run();
      outcomes.put(step, "%d ms".formatted(millisecondsSince(start)));
    } catch (RuntimeException e) {
      outcomes.put(step, "failed after %d ms".formatted(millisecondsSince(start)));
      LOGGER.warn(STEP_FAILED_MESSAGE, step, e);
    }
  }

  private long millisecondsSince(Instant start) {
    return Duration.between(start, clock.instant()).toMillis();
  }

  private void lookUpUnusedCustomer() {
    try {
      customerService.getCustomerByCristinId(UNUSED_CRISTIN_ID);
    } catch (NotFoundException expected) {
    }
  }
}
