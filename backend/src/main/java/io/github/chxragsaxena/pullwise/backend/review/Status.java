package io.github.chxragsaxena.pullwise.backend.review;

// Where a review is in its lifecycle. The text values are what the API and database use.
public enum Status {
  QUEUED("queued"),
  FETCHING_PR("fetching_pr"),
  ANALYZING("analyzing"),
  REVIEWING("reviewing"),
  COMPLETED("completed"),
  FAILED("failed");

  public final String value;

  Status(String value) {
    this.value = value;
  }

  // A finished review never changes again.
  public boolean isTerminal() {
    return this == COMPLETED || this == FAILED;
  }

  public static Status fromValue(String value) {
    for (Status s : values()) {
      if (s.value.equals(value)) {
        return s;
      }
    }
    throw new IllegalArgumentException("unknown status " + value);
  }
}
