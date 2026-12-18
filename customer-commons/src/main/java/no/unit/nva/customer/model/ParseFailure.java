package no.unit.nva.customer.model;

import static java.util.Objects.nonNull;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonMappingException;
import nva.commons.apigateway.exceptions.BadRequestException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Turns a failed parse into a {@link BadRequestException} that does not repeat the input. Jackson
 * messages and locations can quote the input, so only the exception type, the property path and the
 * line and column are logged.
 */
final class ParseFailure {

  private static final Logger LOGGER = LoggerFactory.getLogger(ParseFailure.class);

  private ParseFailure() {}

  static BadRequestException badRequest(String message, Exception cause) {
    LOGGER.warn("{}: {}", message, describeWithoutValues(cause));
    return new BadRequestException(message);
  }

  private static String describeWithoutValues(Exception exception) {
    var description = new StringBuilder(exception.getClass().getSimpleName());
    if (exception instanceof JsonMappingException mappingException
        && !mappingException.getPath().isEmpty()) {
      description.append(" at ").append(mappingException.getPathReference());
    }
    if (exception instanceof JsonProcessingException processingException
        && nonNull(processingException.getLocation())) {
      var location = processingException.getLocation();
      description.append(
          " (line %d, column %d)".formatted(location.getLineNr(), location.getColumnNr()));
    }
    return description.toString();
  }
}
