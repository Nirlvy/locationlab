package dev.nirlvy.locationlab.core;

/** Classify a single system reading. No background subscription or retained coordinates. */
public final class DeliveryCheck {
  private DeliveryCheck() {}

  public static final long MAX_AGE_MILLIS = 3500;
  public static final double MAX_DISTANCE_METRES = 1.0;

  public enum Result {
    MATCH,
    DEVIATION,
    UNMARKED,
    STALE,
    MISSING
  }

  public static Result classify(
      long now, long applied, long recorded, boolean mock, double metres) {
    Result result = compareFix(now, applied, recorded, metres);
    if (!mock && (result == Result.MATCH || result == Result.DEVIATION)) return Result.UNMARKED;
    return result;
  }

  public static Result compareFix(long now, long applied, long recorded, double metres) {
    if (recorded <= 0 || !Double.isFinite(metres) || metres < 0) return Result.MISSING;
    if (recorded < applied || recorded > now || now - recorded > MAX_AGE_MILLIS)
      return Result.STALE;
    return metres <= MAX_DISTANCE_METRES ? Result.MATCH : Result.DEVIATION;
  }
}
