package dev.nirlvy.locationlab.core;

import static dev.nirlvy.locationlab.core.DeliveryCheck.Result.*;
import static org.junit.Assert.*;

import org.junit.Test;

public class DeliveryCheckTest {
  @Test
  public void onlyFreshMarkedPointsCanMatch() {
    assertEquals(MATCH, DeliveryCheck.classify(5000, 1000, 1500, true, 1));
    assertEquals(DEVIATION, DeliveryCheck.classify(5000, 1000, 4999, true, 1.1));
    assertEquals(UNMARKED, DeliveryCheck.classify(5000, 1000, 4999, false, 0));
    assertEquals(UNMARKED, DeliveryCheck.classify(5000, 1000, 4999, false, 500));
    assertEquals(STALE, DeliveryCheck.classify(5000, 1000, 1499, true, 0));
    assertEquals(STALE, DeliveryCheck.classify(5000, 4600, 4500, true, 0));
    assertEquals(STALE, DeliveryCheck.classify(5000, 4600, 5001, true, 0));
    assertEquals(MISSING, DeliveryCheck.classify(5000, 4600, 0, false, 0));
    assertEquals(MISSING, DeliveryCheck.classify(5000, 4600, 4900, true, Double.NaN));
  }
}
