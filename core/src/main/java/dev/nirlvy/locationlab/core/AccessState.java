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

  // An expired one-time grant also returns false for shouldShowRequestPermissionRationale.
  // Only a recorded denial is a reason to route the user away from the permission dialog.
  public static boolean needsSettings(
      boolean granted, boolean deniedBefore, boolean showRationale) {
    return !granted && deniedBefore && !showRationale;
  }
}
