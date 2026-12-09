package dev.nirlvy.locationlab.core;

import java.util.ArrayList;
import java.util.List;

/** Required conditions only. Optional notification / battery settings never gate a session. */
public record AccessState(
    boolean precise, boolean approximate, boolean locationEnabled, boolean mockSelected) {
  public enum Missing {
    PRECISE_LOCATION,
    LOCATION_SWITCH,
    MOCK_APP
  }

  public List<Missing> missing(boolean requireMock) {
    List<Missing> result = new ArrayList<>();
    if (!precise) result.add(Missing.PRECISE_LOCATION);
    if (!locationEnabled) result.add(Missing.LOCATION_SWITCH);
    if (requireMock && !mockSelected) result.add(Missing.MOCK_APP);
    return List.copyOf(result);
  }

  public boolean ready(boolean requireMock) {
    return missing(requireMock).isEmpty();
  }

  public static boolean needsSettings(
      boolean granted, boolean requestedBefore, boolean showRationale) {
    return !granted && requestedBefore && !showRationale;
  }
}
