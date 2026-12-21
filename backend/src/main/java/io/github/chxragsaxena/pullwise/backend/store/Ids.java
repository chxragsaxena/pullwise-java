package io.github.chxragsaxena.pullwise.backend.store;

// API ids are strings; the database uses positive numbers.
public class Ids {

  // The database id, or null if the text is not a valid id (treated as "not found").
  public static Long parse(String id) {
    try {
      long n = Long.parseLong(id);
      return n > 0 ? n : null;
    } catch (NumberFormatException | NullPointerException e) {
      return null;
    }
  }
}
