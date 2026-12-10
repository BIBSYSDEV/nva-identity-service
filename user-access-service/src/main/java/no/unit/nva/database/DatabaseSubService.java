package no.unit.nva.database;

import nva.commons.core.attempt.Failure;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.enhanced.dynamodb.DynamoDbEnhancedClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;

public class DatabaseSubService {

  private static final Logger logger = LoggerFactory.getLogger(DatabaseSubService.class);
  protected DynamoDbEnhancedClient client;

  protected DatabaseSubService(DynamoDbClient client) {
    this.client = DynamoDbEnhancedClient.builder().dynamoDbClient(client).build();
  }

  protected static <T> RuntimeException handleError(Failure<T> fail) {
    logger.error("Error fetching user:", fail.getException());
    if (fail.getException() instanceof RuntimeException) {
      return (RuntimeException) fail.getException();
    } else {
      throw new RuntimeException(fail.getException());
    }
  }
}
