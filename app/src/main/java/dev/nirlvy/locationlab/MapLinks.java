package dev.nirlvy.locationlab;

import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.CoordinateSystem;
import java.util.regex.*;
import okhttp3.HttpUrl;

/** Only the canonical Amap short-URL token can cause a network request. No redirect is followed. */
final class MapLinks {
  static final int MAX_INPUT = 4096;
  private static final Pattern SHORT =
      Pattern.compile("(?i)^https?://surl\\.amap\\.com/([a-z0-9_-]{4,64})/?(?:[?#].*)?$");
  private static final Pattern WEB = Pattern.compile("(?i)https?://");
  private static final String LINK_ERROR = "请使用含经纬度的地图标注或高德地点分享链接";

  private MapLinks() {}

  static String extract(String text) {
    if (text.length() > MAX_INPUT) throw new IllegalArgumentException("分享内容过长，请只粘贴地点链接");
    Matcher web = WEB.matcher(text);
    if (!web.find()) return text;
    int start = web.start();
    if (web.find() || text.substring(0, start).contains("://"))
      throw new IllegalArgumentException("请每次只粘贴一个地点链接");
    String link = text.substring(start).split("[\\s　<>“”【】《》]", 2)[0];
    if (link.regionMatches(true, 0, "https://surl.amap.com/", 0, "https://surl.amap.com/".length())
        || link.regionMatches(
            true, 0, "http://surl.amap.com/", 0, "http://surl.amap.com/".length())) {
      link = link.split("[。！；，、）]", 2)[0];
    }
    return link.replaceFirst("[。！；，、）】]+$", "");
  }

  static HttpUrl shortLink(String text) {
    String link = extract(text.trim());
    if (!link.contains("://")) return null;
    Matcher m = SHORT.matcher(link);
    if (m.matches()) return HttpUrl.get("https://surl.amap.com/" + m.group(1));
    HttpUrl url = validated(link);
    if (url.host().equals("wb.amap.com")
        || url.host().equals("uri.amap.com")
        || url.host().equals("api.map.baidu.com")) return null;
    if (url.host().equals("j.map.baidu.com"))
      throw new IllegalArgumentException("百度短链通常只有地点编号，请粘贴百度经纬度或标注链接");
    throw new IllegalArgumentException(LINK_ERROR);
  }

  static HttpUrl validated(String raw) {
    HttpUrl url = HttpUrl.parse(raw);
    if (url == null
        || !url.username().isEmpty()
        || !url.password().isEmpty()
        || url.port() != (url.isHttps() ? 443 : 80)
        || raw.contains("\\")) throw new IllegalArgumentException(LINK_ERROR);
    return url;
  }

  static PlaceResult redirect(String location) {
    if (location == null || location.length() > 32768)
      throw new IllegalArgumentException("高德链接中没有可用的地点");
    HttpUrl url = validated(location);
    if (!url.host().equals("wb.amap.com")
        || !url.encodedPath().equals("/")
        || url.queryParameterValues("p").size() + url.queryParameterValues("q").size() != 1)
      throw new IllegalArgumentException("请分享单个高德地点，路线、合集和无坐标链接暂不支持");
    String p = url.queryParameter("p");
    boolean poi = p != null;
    String value = poi ? p : url.queryParameter("q");
    try {
      if (value == null) throw new IllegalArgumentException();
      String[] fields = value.split(",", -1);
      int offset = poi ? 1 : 0;
      if (fields.length < offset + 3 || fields[offset + 2].isBlank())
        throw new IllegalArgumentException();
      // Amap's shared POI (p) and dropped pin (q) use latitude before longitude.
      double lat = Double.parseDouble(fields[offset]);
      double lon = Double.parseDouble(fields[offset + 1]);
      if (lat == 0 && lon == 0) throw new IllegalArgumentException();
      Coordinate point = CoordinateSystem.GCJ02.toWgs(new Coordinate(lat, lon));
      String address = poi && fields.length >= 5 ? fields[4] : "";
      return new PlaceResult(fields[offset + 2], address, point, "高德分享");
    } catch (IllegalArgumentException ex) {
      throw new IllegalArgumentException("高德分享中缺少有效坐标，请在地点详情页重新分享");
    }
  }
}
