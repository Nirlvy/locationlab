package dev.nirlvy.locationlab;

import android.os.*;
import dev.nirlvy.locationlab.core.Coordinate;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import okhttp3.*;

/**
 * Explicit searches only: no device location, autocomplete, automatic retries or background
 * polling.
 */
final class PlaceSearchClient implements AutoCloseable {
  static final String DEFAULT_ENDPOINT = "https://photon.komoot.io/api/";
  private static final OkHttpClient HTTP =
      new OkHttpClient.Builder()
          .connectTimeout(8, TimeUnit.SECONDS)
          .readTimeout(10, TimeUnit.SECONDS)
          .callTimeout(15, TimeUnit.SECONDS)
          .retryOnConnectionFailure(false)
          .build();

  private record Cached(long at, List<PlaceResult> results) {}

  private static final Map<String, Cached> cache = new LinkedHashMap<>();
  private static long nextRequest;
  private final Handler handler = new Handler(Looper.getMainLooper());
  private Call call;
  private int generation;

  interface Callback {
    void success(List<PlaceResult> places);

    void failure(String message);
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

  void search(String input, String endpoint, Callback callback) {
    cancel();
    int token = generation;
    String query = input.trim();
    if (query.length() < 2 || query.length() > 100) {
      callback.failure("请输入 2～100 个字符的地点或地址");
      return;
    }
    if (query.matches("[+\\-\\d.,，\\s]+") && (query.contains(",") || query.contains("，"))) {
      try {
        String[] pair = query.split("[,，]", -1);
        if (pair.length != 2) throw new IllegalArgumentException();
        Coordinate point =
            new Coordinate(Double.parseDouble(pair[0].trim()), Double.parseDouble(pair[1].trim()));
        callback.success(List.of(new PlaceResult("经纬度位置", "WGS84 · 本地解析", point)));
      } catch (IllegalArgumentException e) {
        callback.failure("坐标格式：纬度, 经度；纬度 ±90，经度 ±180");
      }
      return;
    }
    if (!validEndpoint(endpoint)) {
      callback.failure("搜索服务地址无效，请在设置中检查 HTTPS 地址");
      return;
    }
    String cacheKey = endpoint + "\n" + query;
    long delay;
    synchronized (cache) {
      Cached hit = cache.get(cacheKey);
      long now = SystemClock.elapsedRealtime();
      if (hit != null && now - hit.at < 600000) {
        callback.success(hit.results);
        return;
      }
      long start = Math.max(now, nextRequest);
      nextRequest = start + 1200;
      delay = start - now;
    }
    handler.postDelayed(
        () -> {
          if (generation != token) return;
          HttpUrl url =
              HttpUrl.parse(endpoint)
                  .newBuilder()
                  .addQueryParameter("q", query)
                  .addQueryParameter("limit", "8")
                  .addQueryParameter("lang", "default")
                  .build();
          Request request =
              new Request.Builder()
                  .url(url)
                  .header("User-Agent", "DingDian/0.2.4 (Android; dev.nirlvy.locationlab)")
                  .header("Accept", "application/json")
                  .build();
          call = HTTP.newCall(request);
          call.enqueue(
              new okhttp3.Callback() {
                public void onFailure(Call requestCall, IOException failure) {
                  if (!requestCall.isCanceled())
                    deliver(token, () -> callback.failure("搜索连接失败或超时，请检查网络后重试"));
                }

                public void onResponse(Call requestCall, Response response) {
                  try (response) {
                    if (!response.isSuccessful()) {
                      String message =
                          response.code() == 429
                              ? "搜索服务繁忙，请稍后重试"
                              : "搜索服务暂不可用（" + response.code() + "），请稍后重试";
                      deliver(token, () -> callback.failure(message));
                      return;
                    }
                    if (response.body() == null) throw new IOException("Empty response");
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                    try (InputStream stream = response.body().byteStream()) {
                      byte[] buffer = new byte[8192];
                      int n;
                      while ((n = stream.read(buffer)) != -1) {
                        if (requestCall.isCanceled()) return;
                        if (bytes.size() + n > 512000) throw new IOException("Response too large");
                        bytes.write(buffer, 0, n);
                      }
                    }
                    List<PlaceResult> places =
                        PlaceResult.parsePhoton(bytes.toString(StandardCharsets.UTF_8.name()));
                    synchronized (cache) {
                      if (cache.size() >= 24) cache.remove(cache.keySet().iterator().next());
                      cache.put(cacheKey, new Cached(SystemClock.elapsedRealtime(), places));
                    }
                    deliver(token, () -> callback.success(places));
                  } catch (Exception failure) {
                    if (!requestCall.isCanceled())
                      deliver(token, () -> callback.failure("未能读取搜索结果，请重试或更换关键词"));
                  }
                }
              });
        },
        delay);
  }

  private void deliver(int token, Runnable action) {
    handler.post(
        () -> {
          if (token == generation) action.run();
        });
  }

  void cancel() {
    generation++;
    handler.removeCallbacksAndMessages(null);
    if (call != null) call.cancel();
    call = null;
  }

  public void close() {
    cancel();
  }
}
