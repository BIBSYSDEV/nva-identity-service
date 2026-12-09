package no.unit.nva.customer.create;

import static java.net.HttpURLConnection.HTTP_BAD_REQUEST;
import static no.unit.nva.commons.json.JsonUtils.dtoObjectMapper;
import static no.unit.nva.customer.CustomerHandler.INVALID_CRISTIN_ID;
import static no.unit.nva.customer.model.PublicationWorkflow.REGISTRATOR_PUBLISHES_METADATA_AND_FILES;
import static no.unit.nva.customer.model.PublicationWorkflow.REGISTRATOR_PUBLISHES_METADATA_ONLY;
import static no.unit.nva.customer.testing.CustomerDataGenerator.cristinOrgId;
import static no.unit.nva.customer.testing.CustomerDataGenerator.randomAllowFileUploadForTypes;
import static no.unit.nva.customer.testing.CustomerDataGenerator.randomCristinOrgId;
import static no.unit.nva.customer.testing.CustomerDataGenerator.randomDoiAgent;
import static no.unit.nva.customer.testing.CustomerDataGenerator.randomRightsRetentionStrategy;
import static no.unit.nva.customer.testing.TestHeaders.getRequestHeaders;
import static no.unit.nva.customer.testing.TestHeaders.getResponseHeaders;
import static no.unit.nva.testutils.RandomDataGenerator.randomElement;
import static no.unit.nva.testutils.RandomDataGenerator.randomString;
import static no.unit.nva.testutils.RandomDataGenerator.randomUri;
import static nva.commons.apigateway.AccessRight.MANAGE_CUSTOMERS;
import static nva.commons.core.attempt.Try.attempt;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.core.Is.is;
import static org.hamcrest.core.IsEqual.equalTo;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import com.amazonaws.services.lambda.runtime.Context;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.time.Instant;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import no.unit.nva.customer.model.ApplicationDomain;
import no.unit.nva.customer.model.CustomerDto;
import no.unit.nva.customer.model.CustomerDto.DoiAgentDto;
import no.unit.nva.customer.model.CustomerDto.ServiceCenter;
import no.unit.nva.customer.model.PublicationInstanceTypes;
import no.unit.nva.customer.model.Sector;
import no.unit.nva.customer.service.CustomerService;
import no.unit.nva.customer.service.impl.DynamoDBCustomerService;
import no.unit.nva.customer.testing.LocalCustomerServiceDatabase;
import no.unit.nva.identityservice.json.JsonConfig;
import no.unit.nva.stubs.FakeContext;
import no.unit.nva.testutils.HandlerRequestBuilder;
import nva.commons.apigateway.GatewayResponse;
import nva.commons.apigateway.exceptions.BadRequestException;
import nva.commons.core.Environment;
import org.hamcrest.collection.IsIterableContainingInAnyOrder;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.zalando.problem.Problem;

public class CreateCustomerHandlerTest extends LocalCustomerServiceDatabase {

  private CustomerService customerService;
  private CreateCustomerHandler handler;
  private Context context;
  private ByteArrayOutputStream outputSteam;
  private URI testServiceCenterUri = randomUri();

  @BeforeEach
  public void setUp() {
    super.setupDatabase();
    customerService = new DynamoDBCustomerService(this.dynamoClient);
    handler = new CreateCustomerHandler(customerService, new Environment());
    context = new FakeContext();
    outputSteam = new ByteArrayOutputStream();
  }

  @AfterEach
  public void close() {
    super.deleteDatabase();
  }

  @Test
  void requestToHandlerReturnsCustomerCreated() throws BadRequestException, IOException {
    var requestBody = CreateCustomerRequest.fromCustomerDto(validCustomerDto());
    var response = executeRequest(requestBody, CustomerDto.class);

    assertThat(response.getStatusCode(), is(equalTo(HttpURLConnection.HTTP_CREATED)));
    assertThat(response.getHeaders(), is(equalTo(getResponseHeaders())));

    var actualBody = CustomerDto.fromJson(response.getBody());
    var expectedPersistedInformation = CreateCustomerRequest.fromCustomerDto(actualBody);
    assertThat(expectedPersistedInformation, is(equalTo(requestBody)));
  }

  @Test
  void shouldCreateCustomerWithoutTheDoiAgentInTheRequestBody()
      throws IOException, BadRequestException {
    var requestBody =
        dtoObjectMapper.<ObjectNode>valueToTree(
            CreateCustomerRequest.fromCustomerDto(validCustomerDto()));
    var doiAgentInBody = new DoiAgentDto(randomDoiAgent(randomString()));
    requestBody.set("doiAgent", dtoObjectMapper.valueToTree(doiAgentInBody));

    var response = executeRequest(requestBody, CustomerDto.class);

    assertThat(response.getStatusCode(), is(equalTo(HttpURLConnection.HTTP_CREATED)));
    var createdCustomer = CustomerDto.fromJson(response.getBody());
    assertThat(createdCustomer.getDoiAgent().getPrefix(), is(nullValue()));
    assertThat(createdCustomer.getDoiAgent().getUsername(), is(nullValue()));
  }

  private <I, O> GatewayResponse<O> executeRequest(I request, Class<O> responseType)
      throws IOException {
    return executeRequestWithAuthorization(request, randomUri(), responseType);
  }

  private <I, O> GatewayResponse<O> executeRequestWithAuthorization(
      I request, URI authorizedCustomer, Class<O> responseType) throws IOException {
    outputSteam = new ByteArrayOutputStream();
    var input =
        new HandlerRequestBuilder<I>(dtoObjectMapper)
            .withBody(request)
            .withAccessRights(authorizedCustomer, MANAGE_CUSTOMERS)
            .withCurrentCustomer(authorizedCustomer)
            .withHeaders(getRequestHeaders())
            .build();
    handler.handleRequest(input, outputSteam, context);
    return GatewayResponse.fromOutputStream(outputSteam, responseType);
  }

  private CustomerDto.Builder newCustomer() {
    return CustomerDto.builder().withName("New Customer").withCristinId(randomCristinOrgId());
  }

  private CustomerDto validCustomerDto() {
    return newCustomer()
        .withVocabularies(Collections.emptySet())
        .withCustomerOf(randomElement(ApplicationDomain.values()))
        .withRorId(randomUri())
        .withServiceCenter(new ServiceCenter(randomUri(), randomString()))
        .withRightsRetentionStrategy(randomRightsRetentionStrategy())
        .withAllowFileUploadForTypes(Collections.emptySet())
        .build();
  }

  @Test
  void shouldReturnDefaultPublicationWorkflowWhenNoneIsSet()
      throws BadRequestException, IOException {
    var requestBody = CreateCustomerRequest.fromCustomerDto(validCustomerDto());
    var response = executeRequest(requestBody, CustomerDto.class);
    var actualResponseBody = CustomerDto.fromJson(response.getBody());
    assertThat(
        actualResponseBody.getPublicationWorkflow(),
        is(equalTo(REGISTRATOR_PUBLISHES_METADATA_AND_FILES)));
  }

  @Test
  void shouldReturnDefaultSectorInstitutionWhenNoneIsSet() throws BadRequestException, IOException {
    var requestBody = CreateCustomerRequest.fromCustomerDto(validCustomerDto());
    var response = executeRequest(requestBody, CustomerDto.class);
    var actualResponseBody = CustomerDto.fromJson(response.getBody());
    assertThat(actualResponseBody.getSector(), is(equalTo(Sector.UHI)));
    assertThat(actualResponseBody.isNviInstitution(), is(equalTo(false)));
  }

  @Test
  void shouldReturnDefaultRboInstitutionFalseWhenNoneIsSet()
      throws BadRequestException, IOException {
    var requestBody = CreateCustomerRequest.fromCustomerDto(validCustomerDto());
    var response = executeRequest(requestBody, CustomerDto.class);
    var actualResponseBody = CustomerDto.fromJson(response.getBody());
    assertThat(actualResponseBody.isRboInstitution(), is(equalTo(false)));
  }

  @Test
  void shouldReturnDefaultInactiveFromEqualToNullWhenNoneIsSet()
      throws BadRequestException, IOException {
    var requestBody = CreateCustomerRequest.fromCustomerDto(validCustomerDto());
    var response = executeRequest(requestBody, CustomerDto.class);
    var actualResponseBody = CustomerDto.fromJson(response.getBody());
    assertThat(actualResponseBody.getInactiveFrom(), is(nullValue()));
  }

  @Test
  void shouldReturnInactiveFromWhenValueIsSet() throws BadRequestException, IOException {
    var inactiveFrom = Instant.now();
    var customerDto = newCustomer().withInactiveFrom(inactiveFrom).build();
    var requestBody = CreateCustomerRequest.fromCustomerDto(customerDto);
    var response = executeRequest(requestBody, CustomerDto.class);
    var actualResponseBody = CustomerDto.fromJson(response.getBody());

    assertThat(actualResponseBody.getInactiveFrom(), is(equalTo(inactiveFrom)));
  }

  @Test
  void shouldReturnPublicationWorkflowWhenValueIsSet() throws BadRequestException, IOException {
    var customerDto =
        newCustomer()
            .withVocabularies(Collections.emptySet())
            .withPublicationWorkflow(REGISTRATOR_PUBLISHES_METADATA_ONLY)
            .withCustomerOf(randomElement(ApplicationDomain.values()))
            .build();
    var requestBody = CreateCustomerRequest.fromCustomerDto(customerDto);
    var response = executeRequest(requestBody, CustomerDto.class);
    var actualResponseBody = CustomerDto.fromJson(response.getBody());
    assertThat(
        actualResponseBody.getPublicationWorkflow(),
        is(equalTo(REGISTRATOR_PUBLISHES_METADATA_ONLY)));
  }

  @Test
  void shouldReturnPublicationWorkflowErrorWhenValueIsWrong() throws IOException {
    var customerDto =
        newCustomer()
            .withVocabularies(Collections.emptySet())
            .withPublicationWorkflow(REGISTRATOR_PUBLISHES_METADATA_ONLY)
            .build();
    var requestBody =
        CreateCustomerRequest.fromCustomerDto(customerDto)
            .toString()
            .replace(REGISTRATOR_PUBLISHES_METADATA_ONLY.getValue(), "hello");
    var response = executeRequest(requestBody, Problem.class);
    assertThat(response.getStatusCode(), is(equalTo(HTTP_BAD_REQUEST)));
  }

  @Test
  void shouldReturnServiceCenterUriWhenValueIsSet() throws BadRequestException, IOException {
    var customerDto =
        newCustomer()
            .withServiceCenter(new ServiceCenter(testServiceCenterUri, randomString()))
            .build();
    var requestBody = CreateCustomerRequest.fromCustomerDto(customerDto);
    var response = executeRequest(requestBody, CustomerDto.class);
    var actualResponseBody = CustomerDto.fromJson(response.getBody());

    assertThat(actualResponseBody.getServiceCenter().uri(), is(equalTo(testServiceCenterUri)));
  }

  @Test
  void shouldReturnGeneralSupportEnabledWhenValueIsSet() throws BadRequestException, IOException {
    var customerDto = newCustomer().withGeneralSupportEnabled(true).build();
    var requestBody = CreateCustomerRequest.fromCustomerDto(customerDto);
    var response = executeRequest(requestBody, CustomerDto.class);
    var actualResponseBody = CustomerDto.fromJson(response.getBody());

    assertThat(actualResponseBody.isGeneralSupportEnabled(), is(true));
  }

  @Test
  void shouldReturnBadRequestWhenInputIsNotAValidJson() throws IOException {
    var response = executeRequest(randomString(), Problem.class);
    assertThat(response.getStatusCode(), is(equalTo(HTTP_BAD_REQUEST)));
  }

  @Test
  void shouldReturnBadRequestWhenInputIsNotAValidCustomerRequest() throws IOException {
    var body = Map.of("type", randomString());
    var input =
        new HandlerRequestBuilder<String>(dtoObjectMapper)
            .withBody(attempt(() -> JsonConfig.writeValueAsString(body)).orElseThrow())
            .withHeaders(getRequestHeaders());
    var response = executeRequest(input, Problem.class);
    assertThat(response.getStatusCode(), is(equalTo(HTTP_BAD_REQUEST)));
  }

  @Test
  void shouldReturnConflictErrorWhenTryingToCreateCustomerForInstitutionThatIsAleadyCustomer()
      throws IOException {
    var requestBody = CreateCustomerRequest.fromCustomerDto(validCustomerDto());
    executeRequest(requestBody, CustomerDto.class);
    var response = insertCustomerWithSameInstitutionId(requestBody);
    assertThat(response.getStatusCode(), is(equalTo(HttpURLConnection.HTTP_CONFLICT)));
  }

  @Test
  void shouldReturnConflictWhenInstitutionAlreadyHasActiveCustomer() throws IOException {
    var customerAtTopUnit = validCustomerDto();
    customerAtTopUnit.setCristinId(cristinOrgId("185.90.0.0"));
    executeRequest(CreateCustomerRequest.fromCustomerDto(customerAtTopUnit), CustomerDto.class);
    var customerAtOtherUnit = validCustomerDto();
    customerAtOtherUnit.setCristinId(cristinOrgId("185.0.0.0"));

    var response =
        executeRequest(CreateCustomerRequest.fromCustomerDto(customerAtOtherUnit), Problem.class);

    assertThat(response.getStatusCode(), is(equalTo(HttpURLConnection.HTTP_CONFLICT)));
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"https://api.nva.unit.no/cristin/organization/185"})
  void shouldReturnBadRequestWithoutCreatingWhenCristinIdIsNotOrganizationId(URI cristinId)
      throws IOException {
    var customer = validCustomerDto();
    customer.setCristinId(cristinId);

    var response = executeRequest(CreateCustomerRequest.fromCustomerDto(customer), Problem.class);

    assertThat(response.getStatusCode(), is(equalTo(HTTP_BAD_REQUEST)));
    assertThat(response.getBody(), containsString(INVALID_CRISTIN_ID));
    assertThat(customerService.getCustomers(), is(empty()));
  }

  private GatewayResponse<CustomerDto> insertCustomerWithSameInstitutionId(
      CreateCustomerRequest requestBody) throws IOException {
    return executeRequest(requestBody, CustomerDto.class);
  }

  @Test
  void shouldReturnForbiddenWhenNotAuthorized() throws IOException {
    var requestBody = CreateCustomerRequest.fromCustomerDto(validCustomerDto());
    var response = executeRequestWithoutAuthorization(requestBody, randomUri(), CustomerDto.class);
    assertThat(response.getStatusCode(), is(equalTo(HttpURLConnection.HTTP_FORBIDDEN)));
  }

  private <I, O> GatewayResponse<O> executeRequestWithoutAuthorization(
      I request, URI authorizedCustomer, Class<O> responseType) throws IOException {
    outputSteam = new ByteArrayOutputStream();
    var input =
        new HandlerRequestBuilder<I>(dtoObjectMapper)
            .withBody(request)
            .withHeaders(getRequestHeaders())
            .build();
    handler.handleRequest(input, outputSteam, context);
    return GatewayResponse.fromOutputStream(outputSteam, responseType);
  }

  @Test
  void shouldReturnPublicationInstanceTypesWhenValueIsSet()
      throws BadRequestException, IOException {
    var randomAllowFileUploadFor = randomAllowFileUploadForTypes();
    var customerDto = newCustomer().withAllowFileUploadForTypes(randomAllowFileUploadFor).build();
    var requestBody = CreateCustomerRequest.fromCustomerDto(customerDto);
    var response = executeRequest(requestBody, CustomerDto.class);
    var actualResponseBody = CustomerDto.fromJson(response.getBody());

    Set<PublicationInstanceTypes> expectedSet = new HashSet<>(randomAllowFileUploadFor);
    Set<PublicationInstanceTypes> actualSet =
        new HashSet<>(actualResponseBody.getAllowFileUploadForTypes());

    assertThat(actualSet, is(equalTo(expectedSet)));
  }

  @ParameterizedTest
  @NullAndEmptySource
  void shouldReturnAllPublicationInstanceTypesWhenAllowFileUploadForTypesIsNullOrEmpty(
      Set<PublicationInstanceTypes> allowFileUploadForTypes)
      throws BadRequestException, IOException {
    var customerDto = newCustomer().withAllowFileUploadForTypes(allowFileUploadForTypes).build();
    var requestBody = CreateCustomerRequest.fromCustomerDto(customerDto);
    var response = executeRequest(requestBody, CustomerDto.class);
    var actualResponseBody = CustomerDto.fromJson(response.getBody());

    assertThat(
        actualResponseBody.getAllowFileUploadForTypes(),
        IsIterableContainingInAnyOrder.containsInAnyOrder(PublicationInstanceTypes.values()));
  }

  @Test
  void dtoSerializesToJsonAndBack() throws BadRequestException {
    var customerDto =
        newCustomer().withAllowFileUploadForTypes(randomAllowFileUploadForTypes()).build();

    var json = customerDto.toString();
    var deserialized = CustomerDto.fromJson(json);
    assertThat(deserialized, is(equalTo(customerDto)));
    assertEquals(deserialized.hashCode(), customerDto.hashCode());
    assertNotEquals(null, deserialized);
  }
}
