package dev.nirlvy.locationlab;

import java.util.*;

/** Keep the original results if an optional city-qualified retry fails. */
final class PhotonMatches {
  private final PlaceTerms terms;
  private final List<String> queries;
  private final List<PlaceResult> primary = new ArrayList<>(), additional = new ArrayList<>();
  private int index;

  PhotonMatches(PlaceTerms terms) {
    this.terms = terms;
    queries = terms.photonQueries();
  }

  String nextQuery() {
    return queries.get(index);
  }

  boolean needsMore(List<PlaceResult> places) {
    if (index == 0) primary.addAll(places);
    else for (PlaceResult p : terms.supplement(places)) PlaceResult.addUnique(additional, p);
    index++;
    if (primary.isEmpty() && !additional.isEmpty()) return false;
    return index < queries.size() && !terms.goodPhotonMatch(places);
  }

  List<PlaceResult> results() {
    List<PlaceResult> matches = new ArrayList<>(additional);
    // A city-qualified hit on a retry can correct an unrelated fuzzy match on the full name.
    if (additional.isEmpty() || !terms.goodPhotonMatch(additional)) {
      for (PlaceResult p : terms.supplement(primary)) PlaceResult.addUnique(matches, p);
    }
    if (matches.isEmpty() && !terms.selectedCity()) matches.addAll(primary);
    if (!terms.selectedCity()) {
      for (PlaceResult p : primary)
        if (p.name().equals(terms.original())) PlaceResult.addUnique(matches, p);
    }
    matches.sort(Comparator.comparingInt(this::rank));
    return List.copyOf(matches.subList(0, Math.min(matches.size(), PlaceResult.PHOTON_LIMIT)));
  }

  private int rank(PlaceResult p) {
    if (p.name().equals(terms.original())) return -2;
    if (!terms.district().isEmpty()
        && p.address().contains(terms.district())
        && p.name().contains(terms.keyword())) return -1;
    if (p.name().equals(terms.keyword())) return 0;
    if (p.name().startsWith(terms.keyword())) return 1;
    if (p.name().contains(terms.keyword())) return 2;
    return 3;
  }
}
