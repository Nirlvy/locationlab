package dev.nirlvy.locationlab.core;

/** Stable values shared by saved preferences, the service and signed diagnostics. */
public enum LocationMode {
  MOCK("mock", true, false),
  ROOT_COMPAT("root_compat", true, true),
  ROOT("root", false, true);

  public final String id;
  public final boolean usesMock;
  public final boolean usesModule;

  LocationMode(String id, boolean usesMock, boolean usesModule) {
    this.id = id;
    this.usesMock = usesMock;
    this.usesModule = usesModule;
  }

  public static LocationMode from(String id) {
    for (LocationMode mode : values()) if (mode.id.equals(id)) return mode;
    return null;
  }

  public static LocationMode preference(String id) {
    LocationMode mode = from(id);
    return mode == null ? MOCK : mode;
  }

  public static boolean hasMockOutput(String id) {
    LocationMode mode = from(id);
    return mode != null && mode.usesMock;
  }

  public long intervalMillis() {
    return usesMock ? 500 : 1000;
  }
}
