package no.unit.nva.useraccessservice.usercreation.person.cristin;

import static java.net.HttpURLConnection.HTTP_BAD_REQUEST;
import static java.net.HttpURLConnection.HTTP_CONFLICT;
import static java.net.HttpURLConnection.HTTP_FORBIDDEN;
import static java.net.HttpURLConnection.HTTP_INTERNAL_ERROR;
import static java.net.HttpURLConnection.HTTP_NOT_FOUND;
import static java.net.HttpURLConnection.HTTP_UNAUTHORIZED;
import static java.util.stream.Collectors.mapping;
import static java.util.stream.Collectors.toList;
import static no.unit.nva.customer.Constants.defaultCustomerService;
import static no.unit.nva.useraccessservice.constants.ServiceConstants.BOT_FILTER_BYPASS_HEADER_NAME;
import static no.unit.nva.useraccessservice.constants.ServiceConstants.BOT_FILTER_BYPASS_HEADER_VALUE;
import static nva.commons.core.StringUtils.isBlank;
import static nva.commons.core.attempt.Try.attempt;

import io.opentelemetry.instrumentation.annotations.WithSpan;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpClient.Redirect;
import java.net.http.HttpClient.Version;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import no.unit.nva.commons.json.JsonUtils;
import no.unit.nva.customer.service.CustomerService;
import no.unit.nva.useraccessservice.constants.ServiceConstants;
import no.unit.nva.useraccessservice.usercreation.person.Affiliation;
import no.unit.nva.useraccessservice.usercreation.person.IdentityServiceErrorCodes;
import no.unit.nva.useraccessservice.usercreation.person.NationalIdentityNumber;
import no.unit.nva.useraccessservice.usercreation.person.Person;
import no.unit.nva.useraccessservice.usercreation.person.PersonRegistry;
import no.unit.nva.useraccessservice.usercreation.person.cristin.exceptions.IdentityServiceAlreadyExistsException;
import no.unit.nva.useraccessservice.usercreation.person.cristin.exceptions.IdentityServiceException;
import no.unit.nva.useraccessservice.usercreation.person.cristin.exceptions.IdentityServiceMissingRequiredFieldsException;
import no.unit.nva.useraccessservice.usercreation.person.cristin.exceptions.IdentityServiceNotFoundException;
import no.unit.nva.useraccessservice.usercreation.person.cristin.exceptions.IdentityServiceRedirectException;
import no.unit.nva.useraccessservice.usercreation.person.cristin.exceptions.IdentityServiceUnavailableException;
import no.unit.nva.useraccessservice.usercreation.person.cristin.exceptions.IdentityServiceUpstreamBodyParsingException;
import no.unit.nva.useraccessservice.usercreation.person.cristin.exceptions.IdentityServiceUpstreamInternalServerErrorException;
import no.unit.nva.useraccessservice.usercreation.person.cristin.model.CristinAffiliation;
import no.unit.nva.useraccessservice.usercreation.person.cristin.model.CristinPerson;
import nva.commons.core.JacocoGenerated;
import nva.commons.core.attempt.Failure;
import nva.commons.core.paths.UriWrapper;
import nva.commons.secrets.SecretsReader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@SuppressWarnings({"PMD.CouplingBetweenObjects", "PMD.GodClass"})
public final class CristinPersonRegistry implements PersonRegistry {

  public static final String AUTHORIZATION = "Authorization";
  public static final String CRISTIN_CREDENTIALS_SECRET_NAME = "CristinClientBasicAuth";
  public static final String CRISTIN_USERNAME_SECRET_KEY = "username";
  public static final String CRISTIN_PASSWORD_SECRET_KEY = "password";
  private static final Logger LOGGER = LoggerFactory.getLogger(CristinPersonRegistry.class);
  private static final String ERROR_MESSAGE_FORMAT =
      "Request %s %s failed with response code %d: %s";
  private static final String HTTPS_SCHEME = "https";
  private static final String CRISTIN_PATH = "cristin";
  private static final String PERSON_PATH = "person";
  private static final String ORGANIZATION_PATH = "organization";
  private static final String PERSONS_PATH = "persons";
  private static final String CONTENT_TYPE = "Content-Type";
  private static final String APPLICATION_JSON = "application/json";
  private static final int ONE_HUNDRED = 100;
  private static final int SUCCESS_FAMILY = 2;
  private static final int REDIRECT_FAMILY = 3;

  /**
   * Time limit for opening a connection to Cristin. Shorter than the request timeout below, which
   * also covers connecting, so an unreachable Cristin always fails as a connect timeout.
   */
  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(2);

  /**
   * Time limit per Cristin call, not per login: one login can make several calls in a row. The goal
   * is that a hanging Cristin fails and is logged long before the Lambda timeout. Some successful
   * calls take around 3.5 seconds in prod, so the limit stays above that.
   */
  private static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(4);

  /**
   * How old the customer list may get in a login, where each call counts. A new or removed customer
   * is seen within this time.
   */
  public static final Duration CUSTOMER_LIST_MAX_AGE = Duration.ofMinutes(15);

  /**
   * How old the customer list may get in user creation: not at all, since an administrator may
   * create a customer and then its first user straight away.
   */
  public static final Duration FRESH_CUSTOMER_LIST_MAX_AGE = Duration.ZERO;

  /**
   * Time limit for the priming call, connecting included. Priming normally runs before any login,
   * but a runtime restarted after a timeout initializes again inside the next login.
   */
  private static final Duration PRIMING_TIMEOUT = Duration.ofSeconds(1);

  private static final String NATIONAL_ID_PARAMETER = "national_id=[^&]*";
  private static final String MASKED_PARAMETER = "national_id=***********";
  private static final String NO_PERSON_FOUND_MESSAGE =
      "No person found in Cristin for the given national identity number";
  private static final String PERSON_EXISTED_MESSAGE =
      "Person existed in Cristin when creating it, fetching it instead";
  private static final String CREDENTIALS_REJECTED_MESSAGE =
      "Cristin rejected the credentials, reading them again";
  private static final String PRIMED_MESSAGE = "Cristin answered the priming call with {}";

  private final HttpClient httpClient;
  private final URI cristinBaseUri;
  private final String apiDomain;
  private final HttpHeaders defaultRequestHeaders;
  private final CristinCredentialsHolder credentials;
  private final CustomerOrganizations customerOrganizations;
  private final Duration requestTimeout;

  private CristinPersonRegistry(
      HttpClient httpClient,
      URI cristinBaseUri,
      String apiDomain,
      HttpHeaders defaultRequestHeaders,
      CristinCredentialsHolder credentials,
      CustomerOrganizations customerOrganizations,
      Duration requestTimeout) {
    this.httpClient = httpClient;
    this.cristinBaseUri = cristinBaseUri;
    this.apiDomain = apiDomain;
    this.defaultRequestHeaders = defaultRequestHeaders;
    this.credentials = credentials;
    this.customerOrganizations = customerOrganizations;
    this.requestTimeout = requestTimeout;
  }

  /** Reads the customer list again once it is {@link #CUSTOMER_LIST_MAX_AGE} old, for logins. */
  @JacocoGenerated
  public static PersonRegistry defaultPersonRegistry() {
    return defaultPersonRegistry(CUSTOMER_LIST_MAX_AGE);
  }

  /** Reads the customer list for every lookup, so that a customer created a moment ago is found. */
  @JacocoGenerated
  public static PersonRegistry defaultPersonRegistryWithFreshCustomerList() {
    return defaultPersonRegistry(FRESH_CUSTOMER_LIST_MAX_AGE);
  }

  @JacocoGenerated
  private static PersonRegistry defaultPersonRegistry(Duration customerListMaxAge) {
    var defaultRequestHeaders =
        new HttpHeaders().withHeader(BOT_FILTER_BYPASS_HEADER_NAME, BOT_FILTER_BYPASS_HEADER_VALUE);
    return personRegistry(
        newHttpClient(),
        ServiceConstants.CRISTIN_BASE_URI,
        ServiceConstants.API_DOMAIN,
        defaultRequestHeaders,
        new SecretsReader(),
        new CustomerOrganizations(defaultCustomerService(), Clock.systemUTC(), customerListMaxAge),
        DEFAULT_REQUEST_TIMEOUT);
  }

  private static HttpClient newHttpClient() {
    return HttpClient.newBuilder()
        // Pinned since NP-44746 (May 2023) as a fix for connectivity problems against Cristin,
        // copied from nva-cristin-service. Whether it is still needed is unknown. Cristin
        // negotiates HTTP/2 when offered, so removing this changes behaviour, not latency.
        .version(Version.HTTP_1_1)
        .followRedirects(Redirect.NEVER)
        .connectTimeout(CONNECT_TIMEOUT)
        .build();
  }

  /**
   * Reads the Cristin credentials while the registry is built, which in a Lambda is during init, so
   * that the first call does not have to.
   */
  private static PersonRegistry personRegistry(
      HttpClient httpClient,
      URI cristinBaseUri,
      String apiDomain,
      HttpHeaders defaultRequestHeaders,
      SecretsReader secretsReader,
      CustomerOrganizations customerOrganizations,
      Duration requestTimeout) {
    var credentials = CristinCredentialsHolder.readAheadFrom(secretsReader);
    return new CristinPersonRegistry(
        httpClient,
        cristinBaseUri,
        apiDomain,
        defaultRequestHeaders,
        credentials,
        customerOrganizations,
        requestTimeout);
  }

  public static PersonRegistry customPersonRegistry(
      HttpClient httpClient,
      URI cristinBaseUri,
      String apiDomain,
      HttpHeaders defaultRequestHeaders,
      SecretsReader secretsReader,
      CustomerService customerService) {
    return customPersonRegistry(
        httpClient,
        cristinBaseUri,
        apiDomain,
        defaultRequestHeaders,
        secretsReader,
        customerService,
        CUSTOMER_LIST_MAX_AGE);
  }

  public static PersonRegistry customPersonRegistry(
      HttpClient httpClient,
      URI cristinBaseUri,
      String apiDomain,
      HttpHeaders defaultRequestHeaders,
      SecretsReader secretsReader,
      CustomerService customerService,
      Duration customerListMaxAge) {
    return customPersonRegistry(
        httpClient,
        cristinBaseUri,
        apiDomain,
        defaultRequestHeaders,
        secretsReader,
        customerService,
        customerListMaxAge,
        DEFAULT_REQUEST_TIMEOUT);
  }

  public static PersonRegistry customPersonRegistry(
      HttpClient httpClient,
      URI cristinBaseUri,
      String apiDomain,
      HttpHeaders defaultRequestHeaders,
      SecretsReader secretsReader,
      CustomerService customerService,
      Duration customerListMaxAge,
      Duration requestTimeout) {
    return personRegistry(
        httpClient,
        cristinBaseUri,
        apiDomain,
        defaultRequestHeaders,
        secretsReader,
        new CustomerOrganizations(customerService, Clock.systemUTC(), customerListMaxAge),
        requestTimeout);
  }

  private static <T> T fromJson(String responseAsString, Class<T> type) {
    return attempt(() -> JsonUtils.dtoObjectMapper.readValue(responseAsString, type))
        .orElseThrow(CristinPersonRegistry::logAndThrowException);
  }

  /**
   * The parser's message can quote a value from the body, such as a national identity number, so
   * only a masked copy of it is logged, and the parser's exception is not passed on as the cause.
   */
  private static <T> IdentityServiceException logAndThrowException(Failure<T> failure) {
    LOGGER.error(
        "Got unexpected response body from Cristin: {}",
        maskNumbers(String.valueOf(failure.getException().getMessage())));
    return new IdentityServiceUpstreamBodyParsingException(
        "Failed to parse response from Cristin", null);
  }

  @JacocoGenerated
  @SuppressWarnings("PMD.DoNotUseThreads")
  private static void conditionallyInterrupt(Exception e) {
    if (e instanceof InterruptedException) {
      Thread.currentThread().interrupt();
    }
  }

  @Override
  @WithSpan
  public Optional<Person> fetchPersonByNin(NationalIdentityNumber nin) {
    return fetchPersonByNinFromCristin(nin).map(this::asPerson);
  }

  @Override
  public Optional<Person> fetchPersonByIdentifier(String cristinIdentifier) {
    return fetchPersonByIdentifierFromCristin(cristinIdentifier).map(this::asPerson);
  }

  @Override
  public Optional<Person> createPerson(
      NationalIdentityNumber nin, String firstName, String lastName) {
    var person = new CristinPerson(null, firstName, lastName, null, nin.getNin());
    return createOrFetchPerson(person, nin).map(this::asPerson);
  }

  /**
   * Calls the root of the API on a client of its own, closed afterwards so that no connection is
   * kept. The root answers 401 to wrong credentials, so the logged status tells whether they work.
   * A failure is left to the caller to log.
   */
  @Override
  public void prime() {
    try (var primingClient = newHttpClient()) {
      var request = createGetRequest(cristinBaseUri, PRIMING_TIMEOUT);
      var response =
          attempt(() -> primingClient.send(request, BodyHandlers.ofString(StandardCharsets.UTF_8)))
              .orElseThrow();
      LOGGER.info(PRIMED_MESSAGE, response.statusCode());
    }
  }

  @Override
  public void primeCustomerList() {
    customerOrganizations.current();
  }

  /** A person that another login created in the meantime answers 409 and is fetched instead. */
  private Optional<CristinPerson> createOrFetchPerson(
      CristinPerson person, NationalIdentityNumber nin) {
    try {
      return createPerson(person);
    } catch (IdentityServiceAlreadyExistsException e) {
      LOGGER.info(PERSON_EXISTED_MESSAGE);
      return fetchPersonByNinFromCristin(nin);
    }
  }

  private Optional<CristinPerson> createPerson(CristinPerson person) {
    var request = createPostRequest(creatNewPersonQueryUri(), generatePersonPayload(person));
    return Optional.ofNullable(executeRequest(request, CristinPerson.class));
  }

  private HttpRequest createGetRequest(URI uri) {
    return createGetRequest(uri, requestTimeout);
  }

  private HttpRequest createGetRequest(URI uri, Duration timeout) {
    var requestBuilder =
        HttpRequest.newBuilder(uri)
            .timeout(timeout)
            .GET()
            .header(AUTHORIZATION, generateBasicAuthorization(credentials.current()));

    defaultRequestHeaders.stream()
        .forEach(entry -> requestBuilder.header(entry.getKey(), entry.getValue()));

    return requestBuilder.build();
  }

  private HttpRequest createPostRequest(URI uri, String body) {
    var requestBuilder =
        HttpRequest.newBuilder(uri)
            .timeout(requestTimeout)
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .header(CONTENT_TYPE, APPLICATION_JSON)
            .header(AUTHORIZATION, generateBasicAuthorization(credentials.current()));

    defaultRequestHeaders.stream()
        .forEach(entry -> requestBuilder.header(entry.getKey(), entry.getValue()));

    return requestBuilder.build();
  }

  private Person asPerson(CristinPerson cristinPerson) {
    var customers = customerOrganizations.current();
    var personAffiliations =
        cristinPerson.getAffiliations().stream()
            .filter(CristinAffiliation::isActive)
            .map(affiliation -> collectAffiliation(customers, affiliation))
            .flatMap(Optional::stream)
            .collect(
                Collectors.groupingBy(Map.Entry::getKey, mapping(Map.Entry::getValue, toList())))
            .entrySet()
            .stream()
            .map(a -> new Affiliation(a.getKey(), a.getValue()))
            .toList();

    if (personAffiliations.isEmpty()) {
      LOGGER.info(
          "Cristin person {} has no active affiliation at a customer", cristinPerson.getId());
    }

    var missingFields = missingRequiredFields(cristinPerson);
    if (!missingFields.isEmpty()) {
      throw new IdentityServiceMissingRequiredFieldsException(
          "Cristin person %s is missing required fields: %s"
              .formatted(cristinPerson.getId(), String.join(", ", missingFields)));
    }

    return new Person(
        generateCristinIdForPerson(cristinPerson.getId()),
        cristinPerson.getId(),
        cristinPerson.getFirstname(),
        cristinPerson.getSurname(),
        personAffiliations);
  }

  /** Names the missing fields only, since the others hold the person's names. */
  private static List<String> missingRequiredFields(CristinPerson cristinPerson) {
    var missingFields = new ArrayList<String>();
    if (isBlank(cristinPerson.getId())) {
      missingFields.add("id");
    }
    if (isBlank(cristinPerson.getFirstname())) {
      missingFields.add("firstname");
    }
    if (isBlank(cristinPerson.getSurname())) {
      missingFields.add("surname");
    }
    return missingFields;
  }

  private URI generateCristinIdForOrganization(String identifier) {
    return new UriWrapper(HTTPS_SCHEME, apiDomain)
        .addChild(CRISTIN_PATH, ORGANIZATION_PATH, identifier)
        .getUri();
  }

  private URI generateCristinIdForPerson(String identifier) {
    return new UriWrapper(HTTPS_SCHEME, apiDomain)
        .addChild(CRISTIN_PATH, PERSON_PATH, identifier)
        .getUri();
  }

  /**
   * Only an affiliation at a customer counts, under the customer's own organization ID. Matching on
   * the institution number, with no call to Cristin, also keeps an affiliation at a discontinued
   * institution from counting at the institution Cristin redirects it to.
   */
  private Optional<Map.Entry<URI, URI>> collectAffiliation(
      CustomerOrganizations.Snapshot customers, CristinAffiliation cristinAffiliation) {
    return customers
        .forInstitution(cristinAffiliation.getInstitution().getId())
        .map(organizationId ->
            Map.entry(
                organizationId,
                generateCristinIdForOrganization(cristinAffiliation.getUnit().getId())));
  }

  private Optional<CristinPerson> fetchPersonByNinFromCristin(NationalIdentityNumber nin) {

    var request = createGetRequest(createByNationalIdentityNumberQueryUri(nin));

    try {
      var person = executeRequest(request, CristinPerson.class);
      return Optional.ofNullable(person);
    } catch (IdentityServiceNotFoundException e) {
      LOGGER.info(NO_PERSON_FOUND_MESSAGE);
      return Optional.empty();
    }
  }

  /**
   * Any answer that is not a person counts as no person. A Cristin that cannot be queried, because
   * it does not answer in time or its credentials cannot be read, is reported as unavailable.
   */
  private Optional<CristinPerson> fetchPersonByIdentifierFromCristin(String identifier) {
    var request = createGetRequest(creatByIdentifierQueryUri(identifier));
    try {
      return Optional.ofNullable(executeRequest(request, CristinPerson.class));
    } catch (IdentityServiceUnavailableException e) {
      throw e;
    } catch (RuntimeException e) {
      return Optional.empty();
    }
  }

  private URI createByNationalIdentityNumberQueryUri(NationalIdentityNumber nin) {
    return UriWrapper.fromUri(cristinBaseUri)
        .addChild(PERSONS_PATH)
        .addChild("resolve")
        .addQueryParameter("national_id", nin.getNin())
        .getUri();
  }

  private URI creatByIdentifierQueryUri(String identifier) {
    return UriWrapper.fromUri(cristinBaseUri).addChild(PERSONS_PATH).addChild(identifier).getUri();
  }

  private URI creatNewPersonQueryUri() {
    return UriWrapper.fromUri(cristinBaseUri).addChild(PERSONS_PATH).getUri();
  }

  private String generatePersonPayload(CristinPerson person) {
    return attempt(() -> JsonUtils.dtoObjectMapper.writeValueAsString(person)).orElseThrow();
  }

  private <T> T executeRequest(HttpRequest request, Class<T> type) {
    var response = sendWithCredentials(request);
    assertSuccessResponse(request, response);
    return fromJson(response.body(), type);
  }

  /**
   * Cristin rejects kept credentials once the secret has been rotated, so they are read again and
   * the call is repeated once. A second rejection is handled like any other error answer.
   */
  private HttpResponse<String> sendWithCredentials(HttpRequest request) {
    var response = send(httpClient, request);
    if (!rejectsCredentials(response)) {
      return response;
    }
    LOGGER.warn(CREDENTIALS_REJECTED_MESSAGE);
    return send(httpClient, withAuthorization(request, credentials.readAgain()));
  }

  /**
   * Cristin answers 401 to wrong credentials. A 403 would mean that they no longer give access,
   * which fresh credentials may fix too.
   */
  private static boolean rejectsCredentials(HttpResponse<String> response) {
    return response.statusCode() == HTTP_UNAUTHORIZED || response.statusCode() == HTTP_FORBIDDEN;
  }

  private HttpRequest withAuthorization(
      HttpRequest request, CristinCredentials cristinCredentials) {
    return HttpRequest.newBuilder(request, (name, value) -> true)
        .setHeader(AUTHORIZATION, generateBasicAuthorization(cristinCredentials))
        .build();
  }

  private static HttpResponse<String> send(HttpClient client, HttpRequest request) {
    var start = Instant.now();
    try {
      return client.send(request, BodyHandlers.ofString(StandardCharsets.UTF_8));
    } catch (HttpTimeoutException e) {
      var maskedUri = maskSensitiveData(request.uri());
      LOGGER.error(
          "Cristin call to {} timed out after {} ms",
          maskedUri,
          Instant.now().toEpochMilli() - start.toEpochMilli(),
          e);
      throw IdentityServiceUnavailableException.withDetails(maskedUri, e);
    } catch (IOException | InterruptedException e) {
      var maskedUri = maskSensitiveData(request.uri());
      LOGGER.error("Failed to connect to Cristin at {}: {}", maskedUri, e.getMessage(), e);
      conditionallyInterrupt(e);
      throw IdentityServiceUnavailableException.withDetails(maskedUri, e);
    } finally {
      if (LOGGER.isDebugEnabled()) {
        LOGGER.debug(
            "Called {} and got response in {} ms.",
            maskSensitiveData(request.uri()),
            Instant.now().toEpochMilli() - start.toEpochMilli());
      }
    }
  }

  private void assertSuccessResponse(HttpRequest request, HttpResponse<String> response) {
    int statusCode = response.statusCode();
    if (statusCode / ONE_HUNDRED == REDIRECT_FAMILY) {
      var location = response.headers().firstValue("Location").orElse("unknown");
      throw new IdentityServiceRedirectException(
          URI.create(maskSensitiveData(request.uri())), maskNumbers(location), statusCode);
    }
    if (statusCode / ONE_HUNDRED != SUCCESS_FAMILY) {
      var message = generateErrorMessageForResponse(request, response);
      LOGGER.info(message);

      if (HTTP_NOT_FOUND == statusCode) {
        throw new IdentityServiceNotFoundException(message);
      } else if (isAlreadyExists(statusCode, message)) {
        throw new IdentityServiceAlreadyExistsException(message);
      } else if (HTTP_INTERNAL_ERROR <= statusCode) {
        throw new IdentityServiceUpstreamInternalServerErrorException(message);
      } else {
        throw new IdentityServiceException(IdentityServiceErrorCodes.GENERIC_ERROR, message);
      }
    }
  }

  private static boolean isAlreadyExists(int statusCode, String message) {
    return HTTP_CONFLICT == statusCode
        || (HTTP_BAD_REQUEST == statusCode && message.contains("already exists"));
  }

  private String generateErrorMessageForResponse(
      HttpRequest request, HttpResponse<String> response) {
    return String.format(
        ERROR_MESSAGE_FORMAT,
        request.method(),
        maskSensitiveData(request.uri()),
        response.statusCode(),
        maskNumbers(response.body()));
  }

  /** Cristin may echo a national identity number in an error body or a redirect target. */
  private static String maskNumbers(String text) {
    return NationalIdentityNumber.maskAll(text);
  }

  private String generateBasicAuthorization(CristinCredentials cristinCredentials) {
    var toBeEncoded =
        (cristinCredentials.getUsername() + ":" + new String(cristinCredentials.getPassword()))
            .getBytes(StandardCharsets.UTF_8);
    return "Basic " + Base64.getEncoder().encodeToString(toBeEncoded);
  }

  /**
   * The lookup parameter is masked whatever it holds: the value is not always a well-formed number,
   * since it may come from an administrator's request or a hand-set attribute.
   */
  private static String maskSensitiveData(URI uri) {
    return maskNumbers(uri.toString().replaceAll(NATIONAL_ID_PARAMETER, MASKED_PARAMETER));
  }
}
