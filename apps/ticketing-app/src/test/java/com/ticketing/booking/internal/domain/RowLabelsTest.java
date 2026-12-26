package com.ticketing.booking.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * P1-T4 4c: row labels as printed in halls (ADR-012): A..Z, then AA, AB ... AZ, BA ... ZZ, then
 * AAA. Same scheme as spreadsheet columns. Input is the 0-based row index.
 */
class RowLabelsTest {

  @ParameterizedTest(name = "row index {0} → {1}")
  @CsvSource({
    "0, A",
    "1, B",
    "25, Z",
    "26, AA",
    "27, AB",
    "51, AZ",
    "52, BA",
    "701, ZZ",
    "702, AAA"
  })
  void should_labelRowsLikeSpreadsheetColumns_when_givenAZeroBasedIndex(int index, String label) {
    assertThat(RowLabels.of(index)).isEqualTo(label);
  }

  @Test
  void should_reject_when_indexIsNegative() {
    assertThatThrownBy(() -> RowLabels.of(-1)).isInstanceOf(IllegalArgumentException.class);
  }
}
