package no.unit.nva.database;

import static no.unit.nva.useraccessservice.constants.DatabaseIndexDetails.SEARCH_USERS_BY_CRISTIN_IDENTIFIERS;
import static no.unit.nva.useraccessservice.constants.DatabaseIndexDetails.SEARCH_USERS_BY_INSTITUTION_INDEX_NAME;
import static nva.commons.core.attempt.Try.attempt;

import io.opentelemetry.instrumentation.annotations.WithSpan;
import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;
import no.unit.nva.database.IdentityService.Constants;
import no.unit.nva.useraccessservice.dao.UserDao;
import no.unit.nva.useraccessservice.model.UserDto;
import nva.commons.apigateway.exceptions.ConflictException;
import nva.commons.apigateway.exceptions.NotFoundException;
import nva.commons.core.SingletonCollector;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbIndex;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.Key;
import software.amazon.awssdk.enhanced.dynamodb.model.Page;
import software.amazon.awssdk.enhanced.dynamodb.model.QueryConditional;
import software.amazon.awssdk.enhanced.dynamodb.model.QueryEnhancedRequest;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

public class UserService extends DatabaseSubService {

  public static final String USER_NOT_FOUND_MESSAGE = "Could not find user with username: ";
  public static final String USER_ALREADY_EXISTS_ERROR_MESSAGE = "User already exists: ";
  public static final URI EMPTY_CRISTIN_ORG_ID = null;

  private final DynamoDbTable<UserDao> table;
  private final DynamoDbIndex<UserDao> cristinCredentialsIndex;
  private final DynamoDbIndex<UserDao> institutionsIndex;

  public UserService(DynamoDbClient client) {
    super(client);
    this.table = this.client.table(Constants.USERS_AND_ROLES_TABLE, UserDao.TABLE_SCHEMA);
    this.institutionsIndex = this.table.index(SEARCH_USERS_BY_INSTITUTION_INDEX_NAME);
    this.cristinCredentialsIndex = this.table.index(SEARCH_USERS_BY_CRISTIN_IDENTIFIERS);
  }

  /**
   * Fetches a user from the database that has the username specified in the input.
   *
   * @param queryObject the DTO containing the search information.
   * @return the DTO of the user in the database.
   * @throws NotFoundException when there is no use with that username
   */
  public UserDto getUser(UserDto queryObject) throws NotFoundException {
    return getUserAsOptional(queryObject)
        .orElseThrow(
            () -> new NotFoundException(USER_NOT_FOUND_MESSAGE + queryObject.getUsername()));
  }

  private Optional<UserDto> getUserAsOptional(UserDto queryObject) {
    return fetchStoredEntry(queryObject).map(UserDao::toUserDto);
  }

  private Optional<UserDao> fetchStoredEntry(UserDto queryObject) {
    var storedEntry =
        attempt(() -> UserDao.fromUserDto(queryObject))
            .map(this::fetchItem)
            .orElseThrow(DatabaseSubService::handleError);
    return Optional.ofNullable(storedEntry);
  }

  private UserDao fetchItem(UserDao userDao) {
    return table.getItem(userDao);
  }

  /**
   * Fetches a user by username with a strongly consistent read, for callers that read an entry
   * right after it was written.
   */
  @WithSpan
  public Optional<UserDto> fetchUserConsistently(String username) {
    var item = table.getItem(request -> request.key(UserDao.keyFor(username)).consistentRead(true));
    return Optional.ofNullable(item).map(UserDao::toUserDto);
  }

  /**
   * List of users for a specified institution.
   *
   * @param institutionId the id of the institution
   * @return all users of the specified institution.
   */
  public List<UserDto> listUsers(URI institutionId) {
    QueryEnhancedRequest listUsersQuery = createListUsersByInstitutionQuery(institutionId);
    var result = institutionsIndex.query(listUsersQuery);

    var users = result.stream().map(Page::items).flatMap(Collection::stream).toList();
    return users.stream().map(UserDao::toUserDto).collect(Collectors.toList());
  }

  private QueryEnhancedRequest createListUsersByInstitutionQuery(URI institution) {
    return QueryEnhancedRequest.builder()
        .queryConditional(
            QueryConditional.keyEqualTo(
                Key.builder().partitionValue(institution.toString()).build()))
        .consistentRead(false)
        .build();
  }

  /**
   * Adds a user.
   *
   * @param user the user to be added.
   * @return the user to be created
   * @throws ConflictException when the entry exists.
   */
  public UserDto addUser(UserDto user) throws ConflictException {
    checkUserDoesNotAlreadyExist(user);
    var entryWithRolesFromCode = UserDao.fromUserDto(user).withRolesFromCode();
    table.putItem(entryWithRolesFromCode);
    return entryWithRolesFromCode.toUserDto();
  }

  private void checkUserDoesNotAlreadyExist(UserDto user) throws ConflictException {
    if (userAlreadyExists(user)) {
      throw new ConflictException(USER_ALREADY_EXISTS_ERROR_MESSAGE + user.getUsername());
    }
  }

  private boolean userAlreadyExists(UserDto user) {
    return this.getUserAsOptional(user).isPresent();
  }

  /**
   * Update an existing user.
   *
   * @param updateObject the updated user information.
   * @return the user as stored now.
   * @throws NotFoundException when there is no user with the same username in the database.
   */
  public UserDto updateUser(UserDto updateObject) throws NotFoundException {
    var storedEntry = getStoredEntryOrSendNotFoundError(updateObject);
    var desiredEntry = UserDao.fromUserDto(updateObject).withRolesFromCode();
    if (entryHasChanged(storedEntry, desiredEntry)) {
      table.putItem(desiredEntry);
    }
    return desiredEntry.toUserDto();
  }

  private UserDao getStoredEntryOrSendNotFoundError(UserDto queryObject) throws NotFoundException {
    return fetchStoredEntry(queryObject)
        .orElseThrow(
            () -> new NotFoundException(USER_NOT_FOUND_MESSAGE + queryObject.getUsername()));
  }

  /** Also rewrites outdated role copies, which reads hide since they take roles from code. */
  private static boolean entryHasChanged(UserDao storedEntry, UserDao desiredEntry) {
    var storedEntryAsRead = UserDao.fromUserDto(storedEntry.toUserDto());
    return !desiredEntry.equals(storedEntryAsRead)
        || !Objects.equals(desiredEntry.getRoles(), storedEntry.getRoles());
  }

  public List<UserDto> getUsersByByCristinId(URI cristinPersonId) {
    var request =
        createQueryForSearchingInCristinCredentialsIndex(cristinPersonId, EMPTY_CRISTIN_ORG_ID);
    var result = cristinCredentialsIndex.query(request);
    return result.stream()
        .map(Page::items)
        .flatMap(Collection::stream)
        .map(UserDao::toUserDto)
        .collect(Collectors.toList());
  }

  private QueryEnhancedRequest createQueryForSearchingInCristinCredentialsIndex(
      URI cristinPersonId, URI cristinOrgId) {
    var key =
        Optional.ofNullable(cristinOrgId)
            .map(orgId ->
                Key.builder()
                    .partitionValue(cristinPersonId.toString())
                    .sortValue(orgId.toString()))
            .orElseGet(() -> Key.builder().partitionValue(cristinPersonId.toString()))
            .build();
    return QueryEnhancedRequest.builder()
        .queryConditional(QueryConditional.keyEqualTo(key))
        .build();
  }

  public UserDto getUsersByByCristinIdAndCristinOrgId(URI cristinPersonId, URI cristinOrgId) {
    var request = createQueryForSearchingInCristinCredentialsIndex(cristinPersonId, cristinOrgId);
    var result = cristinCredentialsIndex.query(request);

    return result.stream()
        .map(Page::items)
        .flatMap(Collection::stream)
        .map(UserDao::toUserDto)
        .collect(SingletonCollector.collect());
  }
}
