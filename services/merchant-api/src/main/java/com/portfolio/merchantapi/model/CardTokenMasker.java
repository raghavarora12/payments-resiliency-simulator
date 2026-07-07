package com.portfolio.merchantapi.model;

/**
 * Masks card-token-like values before they reach logs or {@code toString()} output. Applied
 * unconditionally per CLAUDE.md's security standard, regardless of the data being synthetic.
 */
public final class CardTokenMasker {

  private static final int VISIBLE_SUFFIX_LENGTH = 4;
  private static final String MASK = "****";

  private CardTokenMasker() {}

  /**
   * Returns the last {@value #VISIBLE_SUFFIX_LENGTH} characters of {@code cardToken} prefixed with
   * {@value #MASK}, or {@value #MASK} alone if the token is shorter than that.
   */
  public static String mask(String cardToken) {
    if (cardToken == null) {
      return MASK;
    }
    if (cardToken.length() <= VISIBLE_SUFFIX_LENGTH) {
      return MASK;
    }
    return MASK + cardToken.substring(cardToken.length() - VISIBLE_SUFFIX_LENGTH);
  }
}
