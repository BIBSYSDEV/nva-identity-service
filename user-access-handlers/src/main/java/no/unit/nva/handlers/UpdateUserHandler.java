package no.unit.nva.handlers;

import static no.unit.nva.handlers.RestrictedRoles.ROLES_REQUIRING_MANAGE_CUSTOMERS;
import static nva.commons.apigateway.AccessRight.MANAGE_CUSTOMERS;
import static nva.commons.apigateway.AccessRight.MANAGE_OWN_AFFILIATION;

import com.amazonaws.services.lambda.runtime.Context;
import java.net.HttpURLConnection;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import no.unit.nva.database.IdentityService;
import no.unit.nva.database.IdentityServiceImpl;
import no.unit.nva.useraccessservice.exceptions.InvalidInputException;
import no.unit.nva.useraccessservice.model.RoleDto;
import no.unit.nva.useraccessservice.model.RoleName;
import no.unit.nva.useraccessservice.model.UserDto;
import nva.commons.apigateway.RequestInfo;
import nva.commons.apigateway.exceptions.ApiGatewayException;
import nva.commons.apigateway.exceptions.ForbiddenException;
import nva.commons.apigateway.exceptions.NotFoundException;
import nva.commons.apigateway.exceptions.UnauthorizedException;
import nva.commons.core.Environment;
import nva.commons.core.JacocoGenerated;

public class UpdateUserHandler extends HandlerAccessingUser<UserDto, Void> {

  public static final String LOCATION_HEADER = "Location";

  public static final String INCONSISTENT_USERNAME_IN_PATH_AND_OBJECT_ERROR =
      "Path username is different from input object's user-id";
  private final IdentityService databaseService;

  @JacocoGenerated
  public UpdateUserHandler() {
    this(new IdentityServiceImpl(), new Environment());
  }

  public UpdateUserHandler(IdentityService databaseService, Environment environment) {
    super(UserDto.class, environment);
    this.databaseService = databaseService;
  }

  @Override
  protected void validateRequest(UserDto userDto, RequestInfo requestInfo, Context context)
      throws ApiGatewayException {
    authorizeRequest(userDto, requestInfo);
    validateRequest(userDto, requestInfo);
  }

  @Override
  protected Void processInput(UserDto input, RequestInfo requestInfo, Context context)
      throws NotFoundException, InvalidInputException, ForbiddenException {

    databaseService.updateUser(input);
    addAdditionalHeaders(addLocationHeaderToResponseSupplier(input));
    return null;
  }

  @Override
  protected Integer getSuccessStatusCode(UserDto input, Void output) {
    return HttpURLConnection.HTTP_ACCEPTED;
  }

  private Supplier<Map<String, String>> addLocationHeaderToResponseSupplier(UserDto input) {
    String location = createUserLocationPath(input);
    return () -> Collections.singletonMap(LOCATION_HEADER, location);
  }

  private String createUserLocationPath(UserDto input) {
    return USERS_RELATIVE_PATH + input.getUsername();
  }

  private void authorizeRequest(UserDto input, RequestInfo requestInfo)
      throws ForbiddenException, NotFoundException, UnauthorizedException {
    if (!isAuthorized(input, requestInfo)) {
      throw new ForbiddenException();
    }
  }

  private boolean isAuthorized(UserDto input, RequestInfo requestInfo)
      throws NotFoundException, UnauthorizedException {
    return requestInfo.clientIsInternalBackend()
        || requestInfo.userIsAuthorized(MANAGE_CUSTOMERS)
        || isAuthorizedUser(input, requestInfo);
  }

  private boolean isAuthorizedUser(UserDto input, RequestInfo requestInfo)
      throws NotFoundException, UnauthorizedException {
    var existingUser = databaseService.getUser(input);
    return requestInfo.userIsAuthorized(MANAGE_OWN_AFFILIATION)
        && requestInfo.getCurrentCustomer().equals(existingUser.getInstitution())
        && identifyingFields(existingUser).equals(identifyingFields(input))
        && !isAlteringRestrictedRoles(input, existingUser);
  }

  private static List<Object> identifyingFields(UserDto user) {
    return Arrays.asList(
        user.getInstitution(),
        user.getCristinId(),
        user.getInstitutionCristinId(),
        user.getAffiliation(),
        user.getFeideIdentifier());
  }

  private boolean isAlteringRestrictedRoles(UserDto input, UserDto existingUser) {
    return !restrictedRoles(input).equals(restrictedRoles(existingUser));
  }

  private static Set<RoleName> restrictedRoles(UserDto user) {
    return user.getRoles().stream()
        .map(RoleDto::getRoleName)
        .filter(ROLES_REQUIRING_MANAGE_CUSTOMERS::contains)
        .collect(Collectors.toSet());
  }

  private void validateRequest(UserDto input, RequestInfo requestInfo)
      throws InvalidInputException {
    String userIdFromPath = extractUsernameFromPathParameters(requestInfo);
    comparePathAndInputObjectUsername(input, userIdFromPath);
  }

  private String extractUsernameFromPathParameters(RequestInfo requestInfo) {
    return Optional.ofNullable(requestInfo.getPathParameters())
        .flatMap(pathParams -> Optional.ofNullable(pathParams.get(USERNAME_PATH_PARAMETER)))
        .map(this::decodeUrlPart)
        .orElseThrow(() -> new RuntimeException(EMPTY_USERNAME_PATH_PARAMETER_ERROR));
  }

  private void comparePathAndInputObjectUsername(UserDto input, String userIdFromPathParameter)
      throws InvalidInputException {
    if (!userIdFromPathParameter.equals(input.getUsername())) {
      throw new InvalidInputException(INCONSISTENT_USERNAME_IN_PATH_AND_OBJECT_ERROR);
    }
  }
}
