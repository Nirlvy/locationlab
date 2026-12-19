package dev.nirlvy.locationlab;

import android.content.Context;
import android.location.Address;
import android.location.Geocoder;
import android.os.Build;
import dev.nirlvy.locationlab.core.Coordinate;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.BiConsumer;

final class SystemPlaceSearch {
  private static final ExecutorService LEGACY = Executors.newSingleThreadExecutor();
  private Future<?> pending;

  void start(Context context, String query, BiConsumer<List<PlaceResult>, String> done) {
    try {
      if (!Geocoder.isPresent()) {
        done.accept(List.of(), "手机未提供系统搜索");
        return;
      }
      Geocoder coder = new Geocoder(context, Locale.SIMPLIFIED_CHINESE);
      if (Build.VERSION.SDK_INT >= 33) {
        coder.getFromLocationName(
            query,
            PlaceResult.SYSTEM_LIMIT,
            new Geocoder.GeocodeListener() {
              @Override
              public void onGeocode(List<Address> addresses) {
                done.accept(convert(addresses, query), "");
              }

              @Override
              public void onError(String message) {
                done.accept(List.of(), "系统搜索暂不可用");
              }
            });
      } else {
        pending =
            LEGACY.submit(
                () -> {
                  try {
                    List<Address> results =
                        coder.getFromLocationName(query, PlaceResult.SYSTEM_LIMIT);
                    done.accept(convert(results, query), "");
                  } catch (IOException | RuntimeException failure) {
                    done.accept(List.of(), "系统搜索暂不可用");
                  }
                });
      }
    } catch (RuntimeException unavailable) {
      done.accept(List.of(), "系统搜索暂不可用");
    }
  }

  void cancel() {
    if (pending != null) pending.cancel(true);
    pending = null;
  }

  private static List<PlaceResult> convert(List<Address> addresses, String query) {
    List<PlaceResult> places = new ArrayList<>();
    if (addresses == null) return places;
    for (Address address : addresses) {
      if (places.size() == PlaceResult.SYSTEM_LIMIT) break;
      if (address == null || !address.hasLatitude() || !address.hasLongitude()) continue;
      try {
        Coordinate point = new Coordinate(address.getLatitude(), address.getLongitude());
        String name = address.getFeatureName();
        if (name == null || name.isBlank()) name = query;
        String detail = address.getAddressLine(0);
        if (detail == null || detail.isBlank() || name.equals(detail)) {
          Set<String> parts = new LinkedHashSet<>();
          for (String part :
              new String[] {
                address.getAdminArea(),
                address.getLocality(),
                address.getSubLocality(),
                address.getThoroughfare(),
                address.getSubThoroughfare()
              }) if (part != null && !part.isBlank() && !part.equals(name)) parts.add(part);
          detail = String.join(" · ", parts);
        }
        PlaceResult.addUnique(places, new PlaceResult(name, detail, point, "系统"));
      } catch (RuntimeException invalid) {
        // Some OEM backends include partial addresses without usable coordinates.
      }
    }
    return places;
  }
}
