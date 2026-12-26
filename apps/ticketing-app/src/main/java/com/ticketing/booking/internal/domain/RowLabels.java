package com.ticketing.booking.internal.domain;

/**
 * Row labels as printed in halls: A..Z, then AA, AB ... ZZ, then AAA (like spreadsheet columns).
 * "Bijective base 26": unlike normal base 26 there is no zero digit, so after Z comes AA.
 */
public final class RowLabels {

  private static final int LETTERS = 26;

  private RowLabels() {}

  /** 0 → A, 25 → Z, 26 → AA, 701 → ZZ, 702 → AAA. */
  public static String of(int index) {
    if (index < 0) {
      throw new IllegalArgumentException("Row index must be 0 or more: " + index);
    }
    StringBuilder label = new StringBuilder();
    int n = index + 1; // count from 1: there is no "row 0"
    while (n > 0) {
      label.append((char) ('A' + (n - 1) % LETTERS)); // last letter first
      n = (n - 1) / LETTERS;
    }
    return label.reverse().toString();
  }
}
