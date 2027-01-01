package dev.nirlvy.locationlab;

import android.content.Context;
import android.os.*;
import dev.nirlvy.locationlab.core.CoordinateSystem;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import okhttp3.*;

/** User-initiated searches only. Results from slow geocoders may arrive after cancellation. */
final class PlaceSearchClient implements AutoCloseable {
  static final String DEFAULT_ENDPOINT = "https://photon.komoot.io/api/";
  private static final OkHttpClient HTTP =
      new OkHttpClient.Builder()
          .connectTimeout(8, TimeUnit.SECONDS)
          .readTimeout(10, TimeUnit.SECONDS)
          .callTimeout(15, TimeUnit.SECONDS)
          .retryOnConnectionFailure(false)
          .followRedirects(false)
          .build();

  enum Source {
    SYSTEM("系统"),
    PHOTON("Photon"),
    TOWNS("城镇地名"),
    AMAP("高德 POI"),
    BAIDU("百度 POI"),
    TENCENT("腾讯地点");

    boolean usesKey() {
      return this == AMAP || this == BAIDU || this == TENCENT;
    }

    static EnumSet<Source> plan(Set<Source> configured) {
      EnumSet<Source> selected = EnumSet.of(SYSTEM, PHOTON, TOWNS);
      for (Source s : configured) if (s.usesKey()) selected.add(s);
      return selected;
    }

    final String label;

    Source(String label) {
      this.label = label;
    }
  }

  interface Callback {
    void update(List<PlaceResult> places, String warning, boolean complete);
  }

  private record Cached(long at, List<PlaceResult> places) {}

  // Only Photon uses the shared cache/limiter. No credentials are used as cache keys.
  private static final Map<String, Cached> cache = new LinkedHashMap<>();
  private static long nextPhotonRequest;
  private final Context context;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private final SystemPlaceSearch system = new SystemPlaceSearch();
  private final List<Call> calls = new ArrayList<>();
  private final List<PlaceTerms.Region> cities;
  private Batch active;

  static final class Batch {
    final EnumSet<Source> pending;
    final List<PlaceResult> results = new ArrayList<>();
    final List<String> warnings = new ArrayList<>();
    final Callback callback;

    Batch(EnumSet<Source> providers, Callback callback) {
      pending = providers.clone();
      this.callback = callback;
    }

    boolean accept(Source provider, List<PlaceResult> places, String warning) {
      if (!pending.remove(provider)) return false;
      for (PlaceResult place : places) PlaceResult.addUnique(results, place);
      if (!warning.isBlank()) warnings.add(warning);
      return true;
    }

    void notifyResults() {
      if (pending.isEmpty() || !results.isEmpty())
        callback.update(List.copyOf(results), String.join(" · ", warnings), pending.isEmpty());
    }
  }

  PlaceSearchClient(Context context) {
    this.context = context.getApplicationContext();
    cities =
        PlaceTerms.regions(
            Arrays.asList(context.getResources().getStringArray(R.array.search_regions)));
  }

  static boolean validEndpoint(String value) {
    HttpUrl url = HttpUrl.parse(value);
    return url != null
        && url.isHttps()
        && url.username().isEmpty()
        && url.password().isEmpty()
        && url.query() == null
        && url.fragment() == null;
  }

  static HttpUrl photonUrl(String endpoint, String query) {
    if (!validEndpoint(endpoint)) throw new IllegalArgumentException("Photon 地址无效，请检查 HTTPS 地址");
    return HttpUrl.get(endpoint)
        .newBuilder()
        .addQueryParameter("q", query)
        .addQueryParameter("limit", String.valueOf(PlaceResult.PHOTON_LIMIT))
        .addQueryParameter("lang", "default")
        .build();
  }

  static HttpUrl amapUrl(String query, String key) {
    if (query.length() > 80) throw new IllegalArgumentException("高德关键词最多 80 个字符");
    return HttpUrl.get("https://restapi.amap.com/v5/place/text")
        .newBuilder()
        .addQueryParameter("key", key)
        .addQueryParameter("keywords", query)
        .addQueryParameter("page_size", String.valueOf(PlaceResult.AMAP_LIMIT))
        .build();
  }

  static HttpUrl vendorUrl(Source source, PlaceTerms terms, String key) {
    String keyword = terms.vendorQuery();
    HttpUrl.Builder builder;
    switch (source) {
      case AMAP -> builder = amapUrl(keyword, key).newBuilder();
      case BAIDU -> {
        if (keyword.length() > 45) throw new IllegalArgumentException("百度关键词最多 45 个字符");
        builder =
            HttpUrl.get("https://api.map.baidu.com/place/v2/search")
                .newBuilder()
                .addQueryParameter("ak", key)
                .addQueryParameter("query", keyword)
                .addQueryParameter("page_size", "20")
                .addQueryParameter("ret_coordtype", "gcj02ll")
                .addQueryParameter("output", "json");
      }
      case TENCENT ->
          builder =
              HttpUrl.get("https://apis.map.qq.com/ws/place/v1/suggestion")
                  .newBuilder()
                  .addQueryParameter("key", key)
                  .addQueryParameter("keyword", keyword)
                  .addQueryParameter("get_subpois", "1")
                  .addQueryParameter("page_index", "1")
                  .addQueryParameter("page_size", "20");
      default -> throw new IllegalArgumentException("请选择高德、百度或腾讯");
    }
    if (!terms.city().isEmpty()) {
      builder.addQueryParameter("region", terms.city());
      if (terms.selectedCity()) {
        if (source == Source.TENCENT) builder.addQueryParameter("region_fix", "1");
        else builder.addQueryParameter("city_limit", "true");
      }
    } else if (source == Source.BAIDU) builder.addQueryParameter("region", "全国");
    return builder.build();
  }

  static HttpUrl townsUrl(String query) {
    return HttpUrl.get("https://geocoding-api.open-meteo.com/v1/search")
        .newBuilder()
        .addQueryParameter("name", query)
        .addQueryParameter("language", "zh")
        .addQueryParameter("countryCode", "CN")
        .addQueryParameter("count", "20")
        .build();
  }

  PlaceTerms terms(String input, String city) {
    return PlaceTerms.of(input, city, cities);
  }

  void search(
      String input,
      String city,
      CoordinateSystem datum,
      String endpoint,
      Map<Source, SearchKey> keys,
      Callback callback) {
    cancel();
    String query = input.trim();
    PlaceTerms terms;
    try {
      HttpUrl link = MapLinks.shortLink(query);
      if (link != null) {
        Batch single = new Batch(EnumSet.of(Source.AMAP), callback);
        active = single;
        request(
            single,
            Source.AMAP,
            link,
            true,
            (places, error) -> deliver(single, Source.AMAP, places, error));
        return;
      }
      PlaceResult local = PlaceQuery.local(query, datum);
      if (local != null) {
        callback.update(List.of(local), "", true);
        return;
      }
      terms = terms(query, city);
    } catch (IllegalArgumentException invalid) {
      callback.update(List.of(), invalid.getMessage(), true);
      return;
    }

    EnumSet<Source> configured = EnumSet.noneOf(Source.class);
    keys.forEach(
        (source, key) -> {
          if (key.configured()) configured.add(source);
        });
    EnumSet<Source> providers = Source.plan(configured);
    Batch batch = new Batch(providers, callback);
    active = batch;
    for (Source source : providers) {
      BiConsumer<List<PlaceResult>, String> done =
          (places, error) -> deliver(batch, source, places, error);
      try {
        switch (source) {
          case SYSTEM -> {
            handler.postDelayed(() -> done.accept(List.of(), "系统搜索超时"), 8000);
            system.start(
                context,
                terms.systemQuery(),
                (places, error) -> handler.post(() -> done.accept(places, error)));
          }
          case PHOTON -> photon(batch, endpoint, new PhotonMatches(terms), done);
          case TOWNS ->
              request(
                  batch,
                  source,
                  townsUrl(terms.keyword()),
                  false,
                  (places, error) ->
                      done.accept(
                          terms.city().isEmpty() ? places : terms.supplement(places), error));
          case AMAP, BAIDU, TENCENT -> {
            String value;
            try {
              value = keys.get(source).read();
            } catch (RuntimeException | GeneralSecurityException | IOException unavailable) {
              done.accept(List.of(), "请在管理密钥中重新配置" + source.label + "密钥");
              continue;
            }
            request(batch, source, vendorUrl(source, terms, value), false, done);
          }
        }
      } catch (IllegalArgumentException invalid) {
        done.accept(List.of(), invalid.getMessage());
      }
    }
  }

  private void photon(
      Batch batch,
      String endpoint,
      PhotonMatches matches,
      BiConsumer<List<PlaceResult>, String> done) {
    HttpUrl url = photonUrl(endpoint, matches.nextQuery());
    String cacheKey = url.toString();
    BiConsumer<List<PlaceResult>, String> received =
        (places, error) -> {
          if (error.isEmpty() && matches.needsMore(places)) photon(batch, endpoint, matches, done);
          else done.accept(matches.results(), error);
        };
    Cached hit = cache.get(cacheKey);
    long now = SystemClock.elapsedRealtime();
    if (hit != null && now - hit.at < 600000) {
      received.accept(hit.places, "");
      return;
    }
    handler.postDelayed(
        new Runnable() {
          @Override
          public void run() {
            if (active != batch) return;
            long start = SystemClock.elapsedRealtime();
            if (start < nextPhotonRequest) {
              handler.postDelayed(this, nextPhotonRequest - start);
              return;
            }
            nextPhotonRequest = start + 1200;
            request(
                batch,
                Source.PHOTON,
                url,
                false,
                (places, error) -> {
                  if (error.isEmpty()) {
                    if (cache.size() >= 24) cache.remove(cache.keySet().iterator().next());
                    cache.put(cacheKey, new Cached(SystemClock.elapsedRealtime(), places));
                  }
                  received.accept(places, error);
                });
          }
        },
        Math.max(0, nextPhotonRequest - now));
  }

  static Request buildRequest(HttpUrl url, boolean share) {
    return new Request.Builder()
        .url(url)
        .header(
            "User-Agent",
            "DingDian/"
                + BuildConfig.VERSION_NAME
                + " (Android; "
                + BuildConfig.APPLICATION_ID
                + ")")
        .header("Accept", share ? "text/html" : "application/json")
        .build();
  }

  private void request(
      Batch owner,
      Source source,
      HttpUrl url,
      boolean share,
      BiConsumer<List<PlaceResult>, String> done) {
    String label = share ? "高德分享" : source.label;
    Call call = HTTP.newCall(buildRequest(url, share));
    calls.add(call);
    call.enqueue(callbackFor(owner, source, label, share, done));
  }

  okhttp3.Callback callbackFor(
      Batch owner,
      Source source,
      String label,
      boolean share,
      BiConsumer<List<PlaceResult>, String> done) {
    return new okhttp3.Callback() {
      private void send(List<PlaceResult> places, String message) {
        handler.post(
            () -> {
              // Only the main-thread active batch governs delivery; OkHttp's callTimeout
              // cancels internally, so gating on !call.isCanceled() would drop timeouts.
              if (active == owner) done.accept(places, message);
            });
      }

      @Override
      public void onFailure(Call requestCall, IOException failure) {
        send(List.of(), label + "连接失败或超时");
      }

      @Override
      public void onResponse(Call requestCall, Response response) {
        try (response) {
          if (share && response.isRedirect()) {
            send(List.of(MapLinks.redirect(response.header("Location"))), "");
            return;
          }
          if (!response.isSuccessful()) {
            send(
                List.of(),
                label
                    + (response.code() == 429
                        ? "请求过多，请稍后重试"
                        : "暂不可用（" + response.code() + "）"));
            return;
          }
          if (share) {
            send(List.of(), "此分享链接没有返回坐标，请分享单个高德地点");
            return;
          }
          if (response.body() == null) throw new IOException("Empty response");
          String json = readBody(response.body().byteStream());
          List<PlaceResult> places =
              switch (source) {
                case PHOTON -> PlaceResult.parsePhoton(json);
                case AMAP -> PlaceResult.parseAmap(json);
                case BAIDU -> PlaceResult.parseBaidu(json);
                case TENCENT -> PlaceResult.parseTencent(json);
                case TOWNS -> PlaceResult.parseTowns(json);
                default -> throw new IllegalStateException("无效搜索来源");
              };
          send(places, "");
        } catch (IllegalArgumentException invalid) {
          send(
              List.of(),
              invalid.getMessage() == null ? label + "地点格式无效" : invalid.getMessage());
        } catch (Exception failure) {
          send(List.of(), label + "结果解析失败，请重试");
        }
      }
    };
  }

  static String readBody(InputStream stream) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    byte[] buffer = new byte[8192];
    int n;
    while ((n = stream.read(buffer)) != -1) {
      if (bytes.size() + n > 512000) throw new IOException("Response too large");
      bytes.write(buffer, 0, n);
    }
    return bytes.toString(StandardCharsets.UTF_8.name());
  }

  // Keep already displayed positions in order so tapping a row cannot select another place.
  private void deliver(Batch batch, Source source, List<PlaceResult> places, String warning) {
    if (active != batch || !batch.accept(source, places, warning)) return;
    if (batch.pending.isEmpty()) {
      active = null;
      handler.removeCallbacksAndMessages(null);
      system.cancel();
      calls.clear();
    }
    batch.notifyResults();
  }

  void cancel() {
    active = null;
    handler.removeCallbacksAndMessages(null);
    system.cancel();
    for (Call call : calls) call.cancel();
    calls.clear();
  }

  public void close() {
    cancel();
  }
}
