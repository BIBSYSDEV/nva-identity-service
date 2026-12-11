package no.unit.nva.database;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import no.unit.nva.useraccessservice.exceptions.InvalidEntryInternalException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;

public class IdentityServiceImplTest extends LocalIdentityService {

  public static final String EXPECTED_EXCEPTION_MESSAGE = "ExpectedExceptionMessage";

  @Test
  public void shouldThrowExceptionWhenClientThrowsException() throws InvalidEntryInternalException {
    var serviceThrowingException = mockServiceThrowsExceptionWhenLoadingAnItem();
    var sampleUser = EntityUtils.createUser();
    Executable action = () -> serviceThrowingException.getUser(sampleUser);
    var exception = assertThrows(RuntimeException.class, action);

    assertThat(exception.getMessage(), containsString(EXPECTED_EXCEPTION_MESSAGE));
  }

  private IdentityService mockServiceThrowsExceptionWhenLoadingAnItem() {
    return new IdentityServiceImpl(mockMapperThrowingException());
  }

  private DynamoDbClient mockMapperThrowingException() {
    var failingClient = mock(DynamoDbClient.class);
    when(failingClient.getItem(any(GetItemRequest.class)))
        .thenAnswer(ignored -> {
          throw new RuntimeException(EXPECTED_EXCEPTION_MESSAGE);
        });
    return failingClient;
  }
}
