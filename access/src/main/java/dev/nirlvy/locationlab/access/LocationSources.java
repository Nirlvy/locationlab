package dev.nirlvy.locationlab.access;

import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import java.util.ArrayList;
import java.util.List;

public final class LocationSources {
  private LocationSources() {}

  public static List<String> system(LocationManager manager) {
    List<String> names =
        new ArrayList<>(List.of(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER));
    if (hasFused(manager)) names.add("fused");
    return names;
  }

  private static boolean hasFused(LocationManager manager) {
    try {
      // Android 9 deliberately omits fused from getAllProviders() even when installed.
      if (Build.VERSION.SDK_INT >= 31) return manager.hasProvider(LocationManager.FUSED_PROVIDER);
      return manager.getAllProviders().contains("fused") || manager.getProvider("fused") != null;
    } catch (RuntimeException unsupported) {
      // Fused lookup is optional. Keep GPS and network on OEMs that reject the query.
      return false;
    }
  }

  /**
   * Called only for providers already found on this device. Android 9–11 unconditionally answer
   * false for the hidden fused provider in isProviderEnabledForUser(). The global switch and the
   * actual subscription result still apply. Android 12 exposes its own flag.
   */
  public static boolean canRequest(LocationManager manager, String provider) {
    if (Build.VERSION.SDK_INT < 31 && "fused".equals(provider)) return manager.isLocationEnabled();
    return manager.isProviderEnabled(provider);
  }

  public static boolean mock(Location location) {
    return Build.VERSION.SDK_INT >= 31 ? location.isMock() : location.isFromMockProvider();
  }
}
