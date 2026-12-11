package no.unit.nva.handlers;

import static no.unit.nva.customer.validator.CustomerConflictValidator.CUSTOMER_ALREADY_EXISTS_MESSAGE;
import static no.unit.nva.handlers.IdentityServiceInitHandler.SIKT_ACTING_USER;
import static no.unit.nva.handlers.IdentityServiceInitHandler.SIKT_CRISTIN_ID;
import static no.unit.nva.testutils.RandomDataGenerator.randomString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.core.Is.is;
import static org.hamcrest.core.IsEqual.equalTo;
import static org.hamcrest.core.IsNot.not;
import static org.hamcrest.core.IsNull.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atMostOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;

import com.amazonaws.services.lambda.runtime.Context;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import no.unit.nva.commons.json.JsonUtils;
import no.unit.nva.customer.service.CustomerService;
import no.unit.nva.customer.service.impl.DynamoDBCustomerService;
import no.unit.nva.customer.testing.LocalCustomerServiceDatabase;
import no.unit.nva.database.IdentityService;
import no.unit.nva.database.IdentityServiceImpl;
import no.unit.nva.database.LocalIdentityService;
import no.unit.nva.stubs.FakeContext;
import no.unit.nva.testutils.HandlerRequestBuilder;
import no.unit.nva.useraccessservice.model.ClientDto;
import nva.commons.apigateway.GatewayResponse;
import nva.commons.apigateway.exceptions.ApiGatewayException;
import nva.commons.apigateway.exceptions.NotFoundException;
import nva.commons.core.Environment;
import nva.commons.logutils.LogRecorder;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zalando.problem.Problem;

class IdentityServiceInitHandlerTest {

  public static final String BACKEND_CLIENT_ID = "some-client-id";
  private IdentityService identityService;
  private ByteArrayOutputStream output;
  private Context context;
  private LocalCustomerServiceDatabase customerServiceLocalDb;
  private LocalIdentityService identityServiceLocalDb;
  private CustomerService customerService;

  @BeforeEach
  public void init() {
    setupCustomerService();
    initializeIdentityService();
    this.context = new FakeContext();

    this.output = new ByteArrayOutputStream();
    this.context = new FakeContext();
  }

  private void initializeIdentityService() {
    this.identityServiceLocalDb = new LocalIdentityService();
    this.identityServiceLocalDb.initializeTestDatabase();
    this.identityService =
        spy(new IdentityServiceImpl(this.identityServiceLocalDb.getDynamoDbClient()));
  }

  private void setupCustomerService() {
    this.customerServiceLocalDb = new LocalCustomerServiceDatabase();
    this.customerServiceLocalDb.setupDatabase();
    this.customerService = new DynamoDBCustomerService(customerServiceLocalDb.getDynamoClient());
  }

  @AfterEach
  public void close() {
    this.customerServiceLocalDb.deleteDatabase();
    this.identityServiceLocalDb.closeDB();
  }

  private InputStream createRequest() throws com.fasterxml.jackson.core.JsonProcessingException {
    return new HandlerRequestBuilder<Void>(JsonUtils.dtoObjectMapper).build();
  }

  @Test
  void shouldCreateSiktCustomer() throws NotFoundException, IOException {
    var handler =
        new IdentityServiceInitHandler(identityService, customerService, new Environment());
    handler.handleRequest(createRequest(), output, context);
    var customer = customerService.getCustomerByCristinId(SIKT_CRISTIN_ID);
    assertThat(customer, is(not(nullValue())));
    assertThat(customer.getCristinId(), is(equalTo(SIKT_CRISTIN_ID)));
  }

  @Test
  void shouldCreateSiktBackendClientDBRow() throws NotFoundException, IOException {
    var handler =
        new IdentityServiceInitHandler(identityService, customerService, new Environment());
    handler.handleRequest(createRequest(), output, context);
    var client =
        identityService.getClient(ClientDto.newBuilder().withClientId(BACKEND_CLIENT_ID).build());
    assertThat(client, is(not(nullValue())));
    assertThat(client.getActingUser(), is(equalTo(SIKT_ACTING_USER)));
  }

  @Test
  void shouldUseExistingSiktCustomerAndLogWhyItWasNotCreated() throws IOException {
    var logRecorder = LogRecorder.forClass(IdentityServiceInitHandler.class);
    var handler =
        new IdentityServiceInitHandler(identityService, customerService, new Environment());
    handler.handleRequest(createRequest(), output, context);
    var secondOutput = new ByteArrayOutputStream();

    handler.handleRequest(createRequest(), secondOutput, context);

    var response = GatewayResponse.fromOutputStream(secondOutput, Void.class);
    assertThat(response.getStatusCode(), is(equalTo(HttpURLConnection.HTTP_OK)));
    Assertions.assertThat(logRecorder.messages())
        .anyMatch(message -> message.contains(CUSTOMER_ALREADY_EXISTS_MESSAGE + ". "));
  }

  @Test
  void shouldNotLookUpSiktCustomerWhenCreatingFailsForAnotherReason()
      throws IOException, ApiGatewayException {
    var failingCustomerService = spy(customerService);
    doThrow(new IllegalArgumentException(randomString()))
        .when(failingCustomerService)
        .createCustomer(any());
    var handler =
        new IdentityServiceInitHandler(identityService, failingCustomerService, new Environment());

    handler.handleRequest(createRequest(), output, context);

    var response = GatewayResponse.fromOutputStream(output, Problem.class);
    assertThat(response.getStatusCode(), is(equalTo(HttpURLConnection.HTTP_INTERNAL_ERROR)));
    verify(failingCustomerService, never()).getCustomerByOrgDomain(any());
  }

  @Test
  void shouldNotCreateDuplicateSiktBackendClientDBRow() throws IOException {
    var handler =
        new IdentityServiceInitHandler(identityService, customerService, new Environment());
    handler.handleRequest(createRequest(), output, context);
    handler.handleRequest(createRequest(), output, context);
    verify(identityService, atMostOnce()).addExternalClient(any());
  }
}
