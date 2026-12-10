package no.unit.nva.database;

import static java.util.Objects.nonNull;
import static java.util.function.Function.identity;
import static no.unit.nva.useraccessservice.constants.DatabaseIndexDetails.SEARCH_USERS_BY_CRISTIN_IDENTIFIERS;
import static no.unit.nva.useraccessservice.constants.DatabaseIndexDetails.SEARCH_USERS_BY_INSTITUTION_INDEX_NAME;
import static no.unit.nva.useraccessservice.dao.UserDao.TYPE_VALUE;
import static no.unit.nva.useraccessservice.interfaces.Typed.TYPE_FIELD;
import static nva.commons.core.attempt.Try.attempt;

import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import no.unit.nva.database.IdentityService.Constants;
import no.unit.nva.useraccessservice.dao.RoleDb;
import no.unit.nva.useraccessservice.dao.UserDao;
import no.unit.nva.useraccessservice.model.DefaultRoleSource;
import no.unit.nva.useraccessservice.model.RoleName;
import no.unit.nva.useraccessservice.model.UserDto;
import nva.commons.apigateway.exceptions.ConflictException;
import nva.commons.apigateway.exceptions.NotFoundException;
import nva.commons.core.SingletonCollector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbIndex;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbTable;
import software.amazon.awssdk.enhanced.dynamodb.Expression;
import software.amazon.awssdk.enhanced.dynamodb.Key;
import software.amazon.awssdk.enhanced.dynamodb.model.Page;
import software.amazon.awssdk.enhanced.dynamodb.model.QueryConditional;
import software.amazon.awssdk.enhanced.dynamodb.model.QueryEnhancedRequest;
import software.amazon.awssdk.enhanced.dynamodb.model.ScanEnhancedRequest;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;

public class UserService extends DatabaseSubService {

  public static final String USER_NOT_FOUND_MESSAGE = "Could not find user with username: ";
  public static final String GET_USER_DEBUG_MESSAGE = "Getting user: ";
  public static final String ADD_USER_DEBUG_MESSAGE = "Adding user: ";
  public static final String USER_ALREADY_EXISTS_ERROR_MESSAGE = "User already exists: ";
  public static final URI EMPTY_CRISTIN_ORG_ID = null;
  private static final Logger logger = LoggerFactory.getLogger(UserService.class);

  /** Every entry the Lambda writes shares these, so the map and access rights are immutable. */
  private static final Map<RoleName, RoleDb> ROLE_DEFINITIONS =
      new DefaultRoleSource()
          .roles().stream()
              .map(role ->
                  RoleDb.newBuilder()
                      .withName(role.getRoleName())
                      .withAccessRights(Set.copyOf(role.getAccessRights()))
                      .build())
              .collect(Collectors.toUnmodifiableMap(RoleDb::getName, identity()));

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
    if (logger.isDebugEnabled()) {
      logger.debug(GET_USER_DEBUG_MESSAGE + convertToStringOrWriteErrorMessage(queryObject));
    }

    UserDto searchResult = attemptToFetchObject(queryObject);
    return Optional.ofNullable(searchResult);
  }

  private UserDto attemptToFetchObject(UserDto queryObject) {
    UserDao userDao =
        attempt(() -> UserDao.fromUserDto(queryObject))
            .map(this::fetchItem)
            .orElseThrow(DatabaseSubService::handleError);
    return nonNull(userDao) ? userDao.toUserDto() : null;
  }

  private UserDao fetchItem(UserDao userDao) {
    return table.getItem(userDao);
  }

  /**
   * Fetches a user by username with a strongly consistent read, for callers that read an entry
   * right after it was written.
   */
  public Optional<UserDto> fetchUserConsistently(String username) {
    var item = table.getItem(request -> request.key(UserDao.keyFor(username)).consistentRead(true));
    return Optional.ofNullable(item).map(UserDao::toUserDto);
  }

  /**
   * List all users at all institutions. Uses an expansive scan-operation and should not be used
   * outside of migration-code
   */
  public List<UserDto> listAllUsers() {

    return this.table.scan(buildScanRequestForAllUsers()).stream()
        .map(Page::items)
        .flatMap(Collection::stream)
        .filter(dao -> TYPE_VALUE.equals(dao.getType()))
        .map(UserDao::toUserDto)
        .toList();
  }

  private static ScanEnhancedRequest buildScanRequestForAllUsers() {
    var expression =
        Expression.builder()
            .expression("#type = :type")
            .putExpressionValue(":type", AttributeValue.builder().s(TYPE_VALUE).build())
            .putExpressionName("#type", TYPE_FIELD)
            .build();
    return ScanEnhancedRequest.builder().filterExpression(expression).build();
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
    if (logger.isDebugEnabled()) {
      logger.debug(ADD_USER_DEBUG_MESSAGE + convertToStringOrWriteErrorMessage(user));
    }

    checkUserDoesNotAlreadyExist(user);
    UserDao databaseEntryWithSyncedRoles = syncRoleDetails(UserDao.fromUserDto(user));
    table.putItem(databaseEntryWithSyncedRoles);
    return databaseEntryWithSyncedRoles.toUserDto();
  }

  private UserDao syncRoleDetails(UserDao updateObject) {
    return userWithSyncedRoles(updateObject);
  }

  private UserDao userWithSyncedRoles(UserDao currentUser) {
    List<RoleDb> roles = currentRoles(currentUser);
    return currentUser.copy().withRoles(roles).build();
  }

  /** Each role as defined in code, which drops the deprecated roles that have no definition. */
  private static List<RoleDb> currentRoles(UserDao currentUser) {
    return currentUser.getRolesNonNull().stream()
        .map(role -> ROLE_DEFINITIONS.get(role.getName()))
        .filter(Objects::nonNull)
        .collect(Collectors.toList());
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
    var existingUser = getExistingUserOrSendNotFoundError(updateObject);
    var updatedObjectWithSyncedRoles = syncRoleDetails(UserDao.fromUserDto(updateObject));
    if (userHasChanged(existingUser, updatedObjectWithSyncedRoles)) {
      updateTable(updatedObjectWithSyncedRoles);
    }
    return updatedObjectWithSyncedRoles.toUserDto();
  }

  private UserDto getExistingUserOrSendNotFoundError(UserDto queryObject) throws NotFoundException {
    return getUserAsOptional(queryObject)
        .orElseThrow(
            () -> new NotFoundException(USER_NOT_FOUND_MESSAGE + queryObject.getUsername()));
  }

  private boolean userHasChanged(UserDto existingUser, UserDao desiredUpdateWithSyncedRoles) {
    return !desiredUpdateWithSyncedRoles.equals(UserDao.fromUserDto(existingUser));
  }

  private void updateTable(UserDao userUpdateWithSyncedRoles) {
    table.putItem(userUpdateWithSyncedRoles);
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
