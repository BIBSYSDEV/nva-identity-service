package no.unit.nva.handlers;

import static java.net.HttpURLConnection.HTTP_CREATED;
import static java.net.HttpURLConnection.HTTP_OK;
import static no.unit.nva.customer.Constants.defaultCustomerService;
import static no.unit.nva.handlers.RestrictedRoles.ROLES_REQUIRING_MANAGE_CUSTOMERS;
import static no.unit.nva.useraccessservice.usercreation.person.NationalIdentityNumber.fromString;
import static nva.commons.apigateway.AccessRight.MANAGE_CUSTOMERS;
import static nva.commons.apigateway.AccessRight.MANAGE_OWN_AFFILIATION;
import static nva.commons.core.attempt.Try.attempt;

import com.amazonaws.services.lambda.runtime.Context;
import java.net.URI;
import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import no.unit.nva.customer.model.CustomerDto;
import no.unit.nva.customer.service.CustomerService;
import no.unit.nva.database.IdentityService;
import no.unit.nva.handlers.models.CreateUserRequest;
import no.unit.nva.useraccessservice.model.RoleDto;
import no.unit.nva.useraccessservice.model.UserDto;
import no.unit.nva.useraccessservice.usercreation.UserCreationContext;
import no.unit.nva.useraccessservice.usercreation.UserEntriesCreatorForPerson;
import no.unit.nva.useraccessservice.usercreation.person.Affiliation;
import no.unit.nva.useraccessservice.usercreation.person.Person;
import no.unit.nva.useraccessservice.usercreation.person.PersonRegistry;
import no.unit.nva.useraccessservice.usercreation.person.cristin.CristinPersonRegistry;
import nva.commons.apigateway.RequestInfo;
import nva.commons.apigateway.exceptions.ApiGatewayException;
import nva.commons.apigateway.exceptions.BadGatewayException;
import nva.commons.apigateway.exceptions.ConflictException;
import nva.commons.apigateway.exceptions.ForbiddenException;
import nva.commons.apigateway.exceptions.UnauthorizedException;
import nva.commons.core.Environment;
import nva.commons.core.JacocoGenerated;
import nva.commons.core.SingletonCollector;
import nva.commons.core.attempt.Failure;
import nva.commons.core.attempt.Try;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@SuppressWarnings("PMD.CouplingBetweenObjects")
public class CreateUserHandler extends HandlerWithEventualConsistency<CreateUserRequest, UserDto> {

  private static final String BAD_GATEWAY_ERROR_MESSAGE =
      "Something went wrong, contact application administrator!";
  private static final String PERSON_NOT_FETCHED_MESSAGE =
      "Could not fetch the person from the person registry";

  /**
   * The person registry reports only affiliations at customers, so this also answers a person
   * without active affiliations.
   */
  private static final String NO_ACTIVE_AFFILIATION_AT_A_CUSTOMER =
      "Person %s has no active affiliations with an Institution that is an NVA customer";

  private static final String NO_ACTIVE_AFFILIATION_AT_THE_CUSTOMER =
      "Person %s has no active affiliation at customer %s";

  /**
   * An administrator may create a customer and its first user right after, so every request reads
   * the customer list.
   */
  private static final Duration CUSTOMER_LIST_MAX_AGE = Duration.ZERO;

  private static final Logger LOGGER = LoggerFactory.getLogger(CreateUserHandler.class);
  private final UserEntriesCreatorForPerson userCreator;
  private final IdentityService identityService;
  private final CustomerService customerService;
  private final PersonRegistry personRegistry;
  private int statusCode;

  @JacocoGenerated
  public CreateUserHandler() {
    var customerService = defaultCustomerService();
    this(
        IdentityService.defaultIdentityService(),
        customerService,
        CristinPersonRegistry.defaultPersonRegistry(customerService, CUSTOMER_LIST_MAX_AGE),
        new Environment());
  }

  public CreateUserHandler(
      IdentityService identityService,
      CustomerService customerService,
      PersonRegistry personRegistry,
      Environment environment) {
    super(CreateUserRequest.class, environment);
    this.userCreator = defaultUserCreator(identityService);
    this.identityService = identityService;
    this.customerService = customerService;
    this.personRegistry = personRegistry;
  }

  private static UserEntriesCreatorForPerson defaultUserCreator(IdentityService identityService) {
    return new UserEntriesCreatorForPerson(identityService);
  }

  @Override
  protected void validateRequest(
      CreateUserRequest createUserRequest, RequestInfo requestInfo, Context context)
      throws ApiGatewayException {
    authorize(createUserRequest, requestInfo);
  }

  @Override
  protected UserDto processInput(CreateUserRequest input, RequestInfo requestInfo, Context context)
      throws ApiGatewayException {

    var existingUser = fetchExistingUser(input);
    if (existingUser.isPresent()) {
      this.statusCode = HTTP_OK;
      return existingUser.get();
    } else {
      this.statusCode = HTTP_CREATED;
      return persistNewUser(input);
    }
  }

  private UserDto persistNewUser(CreateUserRequest input) throws ApiGatewayException {
    return attempt(() -> createNewUser(input))
        .map(userDto -> addRolesAndViewingScope(userDto, input))
        .map(identityService::updateUser)
        .orElseThrow(CreateUserHandler::castToCorrectRuntimeException);
  }

  public static ApiGatewayException castToCorrectRuntimeException(Failure<?> failure) {
    var exception = failure.getException();
    if (exception instanceof ConflictException) {
      return (ConflictException) exception;
    } else {
      final Throwable cause = failure.getException();
      LOGGER.error("Failed to create or update user!", cause);
      return new BadGatewayException(BAD_GATEWAY_ERROR_MESSAGE);
    }
  }

  private UserDto createNewUser(CreateUserRequest input)
      throws ConflictException, BadGatewayException {
    LOGGER.info(
        "Attempting to create new user '{}' at customer '{}'",
        input.cristinIdentifier(),
        input.customerId());
    var person = fetchCristinPersonFromIdentifierOrNin(input).orElseThrow();

    var customersWithActiveAffiliations =
        fetchCustomersWithActiveAffiliations(person.getAffiliations());
    if (customersWithActiveAffiliations.isEmpty()) {
      throw new ConflictException(
          String.format(NO_ACTIVE_AFFILIATION_AT_A_CUSTOMER, person.getIdentifier()));
    }

    var customersFilteredByInput =
        customersWithActiveAffiliations.stream().filter(customerByIdOrCristinId(input)).toList();

    if (customersFilteredByInput.isEmpty()) {
      LOGGER.warn(
          "Person '{}' is affiliated with [{}], which does not include input customer '{}'",
          person.getIdentifier(),
          customersWithActiveAffiliations.stream()
              .map(c -> c.getCristinId() + ":" + c.getId())
              .collect(Collectors.joining(", ")),
          input.customerId());
      throw new ConflictException(
          String.format(
              NO_ACTIVE_AFFILIATION_AT_THE_CUSTOMER, person.getIdentifier(), input.customerId()));
    }

    var customers =
        Collections.singleton(
            customersFilteredByInput.stream().collect(SingletonCollector.collect()));
    var context = new UserCreationContext(person, customers);
    var users = userCreator.createUsers(context);

    return users.stream().collect(SingletonCollector.collect());
  }

  private Predicate<CustomerDto> customerByIdOrCristinId(CreateUserRequest input) {
    return c -> c.getId().equals(input.customerId()) || c.getCristinId().equals(input.customerId());
  }

  private Set<CustomerDto> fetchCustomersWithActiveAffiliations(List<Affiliation> affiliations) {
    return affiliations.stream()
        .map(Affiliation::getInstitutionId)
        .map(attempt(customerService::getCustomerByCristinId))
        .flatMap(Try::stream)
        .collect(Collectors.toSet());
  }

  private UserDto addRolesAndViewingScope(UserDto newUser, CreateUserRequest input) {
    return getEventuallyConsistent(() -> identityService.getUser(newUser))
        .map(UserDto::copy)
        .map(user -> user.withRoles(createUnionOfRoleSets(input, newUser)))
        .map(user -> user.withViewingScope(input.viewingScope()))
        .map(UserDto.Builder::build)
        .orElseThrow();
  }

  private Set<RoleDto> createUnionOfRoleSets(CreateUserRequest input, UserDto newUser) {
    return Stream.of(input.roles(), newUser.getRoles())
        .flatMap(Collection::stream)
        .collect(Collectors.toSet());
  }

  private Optional<UserDto> fetchExistingUser(CreateUserRequest input)
      throws ConflictException, BadGatewayException {
    var cristinPerson = fetchCristinPersonFromIdentifierOrNin(input);
    if (cristinPerson.isPresent()) {
      return fetchUserAtCustomer(cristinPerson.get(), input.customerId());
    } else {
      throw new ConflictException(personIsNotRegisteredError(input));
    }
  }

  private Optional<Person> fetchCristinPersonFromIdentifierOrNin(CreateUserRequest input)
      throws BadGatewayException {
    try {
      return Optional.ofNullable(input.cristinIdentifier())
          .map(personRegistry::fetchPersonByIdentifier)
          .orElseGet(
              () -> personRegistry.fetchPersonByNin(fromString(input.nationalIdentityNumber())));
    } catch (Exception e) {
      LOGGER.error(PERSON_NOT_FETCHED_MESSAGE, e);
      throw new BadGatewayException(BAD_GATEWAY_ERROR_MESSAGE);
    }
  }

  private Optional<UserDto> fetchUserAtCustomer(Person person, URI customerId)
      throws BadGatewayException {
    try {
      return identityService.getUsersByCristinId(person.getId()).stream()
          .filter(userDto -> userDto.getInstitution().equals(customerId))
          .findFirst();
    } catch (Exception e) {
      throw new BadGatewayException(BAD_GATEWAY_ERROR_MESSAGE);
    }
  }

  private String personIsNotRegisteredError(CreateUserRequest input) {
    var personDescription =
        Optional.ofNullable(input.cristinIdentifier())
            .orElse("with the given national identity number");
    return String.format("Person %s is not registered in the Person Registry", personDescription);
  }

  @Override
  protected Integer getSuccessStatusCode(CreateUserRequest input, UserDto output) {
    return statusCode;
  }

  private void authorize(CreateUserRequest input, RequestInfo requestInfo)
      throws ForbiddenException, UnauthorizedException {
    if (userIsInternalBackendOrHasManageOwnAffiliationAccess(requestInfo)) {
      return;
    }

    var roles = input.roles().stream().map(RoleDto::getRoleName).collect(Collectors.toSet());

    if (roles.stream().anyMatch(ROLES_REQUIRING_MANAGE_CUSTOMERS::contains)
        || !requestInfo.userIsAuthorized(MANAGE_OWN_AFFILIATION)
        || !requestInfo.getCurrentCustomer().equals(input.customerId())) {
      throw new ForbiddenException();
    }
  }

  private boolean userIsInternalBackendOrHasManageOwnAffiliationAccess(RequestInfo requestInfo) {
    return requestInfo.clientIsInternalBackend() || requestInfo.userIsAuthorized(MANAGE_CUSTOMERS);
  }
}
