package no.unit.nva.useraccessservice.usercreation;

import static java.util.Collections.emptyList;
import static java.util.Objects.nonNull;
import static java.util.function.Function.identity;
import static nva.commons.core.attempt.Try.attempt;

import io.opentelemetry.instrumentation.annotations.WithSpan;
import java.net.URI;
import java.time.Instant;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import no.unit.nva.customer.model.CustomerDto;
import no.unit.nva.database.IdentityService;
import no.unit.nva.useraccessservice.model.IdentityLink;
import no.unit.nva.useraccessservice.model.LinkedPerson;
import no.unit.nva.useraccessservice.model.RoleDto;
import no.unit.nva.useraccessservice.model.RoleName;
import no.unit.nva.useraccessservice.model.UserDto;
import no.unit.nva.useraccessservice.usercreation.person.Person;
import nva.commons.apigateway.exceptions.ConflictException;
import nva.commons.apigateway.exceptions.NotFoundException;
import nva.commons.core.paths.UriWrapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class UserEntriesCreatorForPerson {
  public static final RoleDto ROLE_FOR_PEOPLE_WITH_ACTIVE_AFFILIATION =
      RoleDto.newBuilder().withRoleName(RoleName.CREATOR).build();
  private static final Logger LOGGER = LoggerFactory.getLogger(UserEntriesCreatorForPerson.class);
  private static final String AT = "@";
  private final IdentityService identityService;

  public UserEntriesCreatorForPerson(IdentityService identityService) {
    this.identityService = identityService;
  }

  @WithSpan
  public List<UserDto> createUsers(UserCreationContext context) {
    return createOrFetchUserEntriesForPerson(context);
  }

  /**
   * Remembers what the person registry answered about a Cognito user: the person row, shared by all
   * the person's users, and then the link row for this user. Both login Lambdas write the rows
   * through here, so they are built in one place.
   */
  public void writeLinkAndPersonRows(
      String username,
      String feideIdentifier,
      String orgFeideDomain,
      Person person,
      Set<CustomerDto> customers,
      Instant registryAnswered) {
    var customerIds = customers.stream().map(CustomerDto::getId).collect(Collectors.toSet());
    identityService.saveLinkedPerson(
        new LinkedPerson(
            person.getId(),
            person.getFirstname(),
            person.getSurname(),
            customerIds,
            registryAnswered));
    identityService.saveLink(
        new IdentityLink(
            username, person.getId(), feideIdentifier, orgFeideDomain, registryAnswered));
  }

  private List<UserDto> createOrFetchUserEntriesForPerson(UserCreationContext context) {
    if (context.getCustomers().isEmpty()) {
      return emptyList();
    }
    var existingEntries = existingEntriesByCustomer(context.getPerson());
    return context.getCustomers().stream()
        .map(customer -> createNewUserObject(customer, context))
        .map(user -> getExistingUserOrCreateNew(user, context, existingEntries))
        .collect(Collectors.toList());
  }

  /** The person's entries from one index query, by the customer's Cristin ID. */
  private Map<URI, UserDto> existingEntriesByCustomer(Person person) {
    return identityService.getUsersByCristinId(person.getId()).stream()
        .collect(
            Collectors.toMap(
                UserDto::getInstitutionCristinId,
                identity(),
                (first, second) -> keepDerivedAndWarn(person, first, second)));
  }

  /**
   * Not expected, since a person has one entry per customer, so we want to hear if it happens.
   * Keeps the entry under the derived username, since the pre-token trigger reads that one.
   */
  private static UserDto keepDerivedAndWarn(Person person, UserDto first, UserDto second) {
    LOGGER.warn(
        "Person {} has more than one entry at customer {}, updating only one",
        first.getCristinId(),
        first.getInstitutionCristinId());
    var derivedUsername = usernameFor(person.getIdentifier(), first.getInstitutionCristinId());
    return derivedUsername.equals(second.getUsername()) ? second : first;
  }

  private UserDto createNewUserObject(CustomerDto customer, UserCreationContext context) {
    var person = context.getPerson();
    var affiliation = person.getConsistentUnitAffiliation(customer.getCristinId());
    var feideIdentifier = context.getFeideIdentifier();
    var personId = context.getPerson().getId();
    var customerCristinId = customer.getCristinId();
    var username = usernameFor(person.getIdentifier(), customerCristinId);
    var user =
        UserDto.newBuilder()
            .withUsername(username)
            .withRoles(Collections.singletonList(ROLE_FOR_PEOPLE_WITH_ACTIVE_AFFILIATION))
            .withFeideIdentifier(feideIdentifier)
            .withInstitution(customer.getId())
            .withGivenName(person.getFirstname())
            .withFamilyName(person.getSurname())
            .withCristinId(personId)
            .withInstitutionCristinId(customer.getCristinId())
            .withAffiliation(affiliation);

    return user.build();
  }

  /**
   * The username of the user entry for a person at a customer. Derived from the two identifiers, so
   * the user keeps access to their resources even if the identity service stack is destroyed, and
   * so the entry can be read by key without an index.
   */
  public static String usernameFor(String personIdentifier, URI customerCristinId) {
    var customerIdentifier = UriWrapper.fromUri(customerCristinId).getLastPathElement();
    return personIdentifier + AT + customerIdentifier;
  }

  private UserDto getExistingUserOrCreateNew(
      UserDto user, UserCreationContext context, Map<URI, UserDto> existingEntries) {
    var existingEntry = existingEntries.get(user.getInstitutionCristinId());
    return nonNull(existingEntry)
        ? attempt(() -> updateUserAffiliation(existingEntry, context.getPerson())).orElseThrow()
        : attempt(() -> fetchLegacyUserWithFeideIdentifier(user, context))
            .or(() -> addUser(user, context.getPerson()))
            .orElseThrow();
  }

  private UserDto fetchLegacyUserWithFeideIdentifier(
      UserDto userWithUpdatedInformation, UserCreationContext context) throws NotFoundException {
    var queryObject = UserDto.newBuilder().withUsername(context.getFeideIdentifier()).build();
    var savedUser = identityService.getUser(queryObject);
    var affiliation =
        context
            .getPerson()
            .getConsistentUnitAffiliation(userWithUpdatedInformation.getInstitutionCristinId());
    var updatedUser =
        savedUser
            .copy()
            .withFeideIdentifier(userWithUpdatedInformation.getFeideIdentifier())
            .withCristinId(userWithUpdatedInformation.getCristinId())
            .withInstitutionCristinId(userWithUpdatedInformation.getInstitutionCristinId())
            .withAffiliation(affiliation)
            .build();
    return identityService.updateUser(updatedUser);
  }

  private UserDto updateUserAffiliation(UserDto existingUser, Person person)
      throws NotFoundException {
    var affiliation = person.getConsistentUnitAffiliation(existingUser.getInstitutionCristinId());
    var updatedUser = existingUser.copy().withAffiliation(affiliation).build();
    return identityService.updateUser(updatedUser);
  }

  /**
   * An entry that exists but that the index did not return, because the index is eventually
   * consistent or because the row carries other identifiers than the person has now, answers with a
   * conflict. It is read by its key, and its identifiers are written again with the affiliation, so
   * that the next login finds it through the index.
   */
  private UserDto addUser(UserDto user, Person person) {
    try {
      return identityService.addUser(user);
    } catch (ConflictException e) {
      return identityService
          .fetchUserConsistently(user.getUsername())
          .map(existing -> attempt(() -> repairIdentifiers(existing, user, person)).orElseThrow())
          .orElseThrow();
    }
  }

  /**
   * The row has the entry's key, which is derived from the identifiers, so they are the entry's.
   */
  private UserDto repairIdentifiers(UserDto existing, UserDto entry, Person person)
      throws NotFoundException {
    var repaired =
        existing
            .copy()
            .withCristinId(entry.getCristinId())
            .withInstitutionCristinId(entry.getInstitutionCristinId())
            .build();
    return updateUserAffiliation(repaired, person);
  }
}
