package com.portfolio.networkclearingprocessor.model;

/** Shared validation regexes, reused by DTOs and the controller's path-variable validation. */
public final class Patterns {

  public static final String UUID =
      "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$";

  private Patterns() {}
}
