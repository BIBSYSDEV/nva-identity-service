package no.unit.nva.customer.validator;

import static no.unit.nva.customer.validator.CristinIdValidator.INVALID_CRISTIN_ID_MESSAGE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import nva.commons.apigateway.exceptions.BadRequestException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class CristinIdValidatorTest {

  @ParameterizedTest
  @NullSource
  @ValueSource(
      strings = {
        "",
        "urn:x",
        "https://example.org",
        "https://api.nva.unit.no/cristin/organization/185",
        "https://api.nva.unit.no/cristin/organization/185.90.0",
        "https://api.nva.unit.no/cristin/organization/185.x.0.0",
        "https://api.nva.unit.no/cristin/person/185.90.0.0",
        "https://api.nva.unit.no/organization/185.90.0.0",
        "http://api.nva.unit.no/cristin/organization/185.90.0.0",
        "https://api.nva.unit.no/cristin/organization/185.90.0.0?lang=nb"
      })
  void shouldRefuseIdThatIsNotCristinOrganizationId(URI cristinId) {
    assertThatThrownBy(() -> CristinIdValidator.validate(cristinId))
        .isInstanceOf(BadRequestException.class)
        .hasMessage(INVALID_CRISTIN_ID_MESSAGE);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "https://api.nva.unit.no/cristin/organization/185.90.0.0",
        "https://api.dev.nva.aws.unit.no/cristin/organization/20754.0.0.0"
      })
  void shouldAcceptCristinOrganizationId(URI cristinId) {
    assertThatCode(() -> CristinIdValidator.validate(cristinId)).doesNotThrowAnyException();
  }

  @Test
  void shouldGiveInstitutionNumberAsFirstOfTheFourNumbers() {
    var unitOfUniversityOfOslo =
        URI.create("https://api.nva.unit.no/cristin/organization/185.90.0.0");

    assertThat(CristinIdValidator.institutionNumber(unitOfUniversityOfOslo)).contains("185");
  }

  @Test
  void shouldGiveNoInstitutionNumberForIdThatIsNotCristinOrganizationId() {
    var personId = URI.create("https://api.nva.unit.no/cristin/person/12345");

    assertThat(CristinIdValidator.institutionNumber(personId)).isEmpty();
  }
}
