package dev.nirlvy.locationlab;

import static org.junit.Assert.*;

import dev.nirlvy.locationlab.PlaceSearchClient.Source;
import dev.nirlvy.locationlab.core.Coordinate;
import dev.nirlvy.locationlab.core.CoordinateSystem;
import java.util.*;
import org.json.*;
import org.junit.Test;

public class ExternalSearchTest {
  private static final List<PlaceTerms.Region> CITIES =
      PlaceTerms.regions(
          List.of(
              "上海|上海市|普陀区|浦东新区|闵行区",
              "深圳|广东省|南山区",
              "北京|北京市|朝阳区",
              "苏州|江苏省|姑苏区",
              "嘉兴|浙江省|桐乡市",
              "长沙|湖南省",
              "西安|陕西省"));
  private static final CoordinateSystem GCJ = CoordinateSystem.GCJ02;
  private static final CoordinateSystem WGS = CoordinateSystem.WGS84;
  private static final String SHORT = "https://surl.amap.com/2xt7NCXR1q110";

  private static PlaceResult example(String name, String city, double lng) {
    return new PlaceResult(name, city, new Coordinate(31, lng), "Photon");
  }

  @Test
  public void separatesCityForFallbackWithoutLosingTheOriginalName() {
    PlaceTerms t = PlaceTerms.of(" 上海环球港 ", "", CITIES);
    assertEquals("上海", t.city());
    assertEquals("环球港", t.keyword());
    assertEquals(List.of("上海环球港", "环球港", "上海 环球港"), t.photonQueries());
    assertEquals("上海环球港", t.systemQuery());
    assertEquals(
        List.of("上海 七宝万科广场", "七宝万科广场"), PlaceTerms.of("上海　七宝万科广场", "", CITIES).photonQueries());
    assertEquals("人民广场站", PlaceTerms.of("上海市人民广场站", "", CITIES).keyword());
    assertEquals("深圳湾科技生态园", PlaceTerms.of("深圳湾科技生态园", "", CITIES).vendorQuery());
    assertEquals("北京大学", PlaceTerms.of("北京大学", "", CITIES).vendorQuery());
    assertEquals(List.of("北京站"), PlaceTerms.of("北京站", "", CITIES).photonQueries());
    assertEquals(List.of("上海"), PlaceTerms.of("上海", "", CITIES).photonQueries());
    assertEquals("环球港", PlaceTerms.of("上海市 环球港", "上海市", CITIES).vendorQuery());
    assertEquals(
        List.of("上海环球港", "环球港", "上海 环球港"), PlaceTerms.of("上海环球港", "上海", CITIES).photonQueries());
    assertEquals("上海路", PlaceTerms.of("上海路", "南京", CITIES).keyword());
    assertEquals("南京 上海路", PlaceTerms.of("上海路", "南京", CITIES).systemQuery());
    assertThrows(
        IllegalArgumentException.class, () -> PlaceTerms.of("环球港", "https://example.org", CITIES));
  }

  @Test
  public void removesOnlyKnownAdministrativePrefixesAndPreservesTheFirstRequest() {
    for (String[] item :
        List.of(
            new String[] {"上海市普陀区环球港", "上海", "普陀区", "环球港"},
            new String[] {"广东省深圳市南山区深圳湾科技生态园", "深圳", "南山区", "深圳湾科技生态园"},
            new String[] {"北京市 朝阳区 三里屯太古里", "北京", "朝阳区", "三里屯太古里"},
            new String[] {"浙江省嘉兴市桐乡市乌镇", "嘉兴", "桐乡市", "乌镇"})) {
      var t = PlaceTerms.of(item[0], "", CITIES);
      assertEquals(item[1], t.city());
      assertEquals(item[2], t.district());
      assertEquals(item[3], t.keyword());
      assertEquals(item[0], t.photonQueries().get(0));
      assertEquals(item[3], t.photonQueries().get(1));
      assertEquals(item[0], t.systemQuery());
    }
    assertEquals("普陀区", PlaceTerms.of("上海市普陀区", "", CITIES).keyword());
    assertEquals("南山区公园", PlaceTerms.of("上海市南山区公园", "", CITIES).keyword());
    assertEquals("上海市普陀区环球港", PlaceTerms.of("上海市普陀区环球港", "北京", CITIES).keyword());
    assertEquals("环球港", PlaceTerms.of("普陀区环球港", "上海", CITIES).keyword());
    assertEquals(
        "广东省深圳市南山区深圳湾科技生态园", PlaceTerms.of("广东省深圳市南山区深圳湾科技生态园", "深圳", CITIES).systemQuery());
  }

  @Test
  public void districtBoostsRelevantBranchesWithoutHidingUnknownAddresses() {
    var plan = new PhotonMatches(PlaceTerms.of("上海普陀区图书馆", "", CITIES));
    var center = example("图书馆", "上海市 · 普陀区", 121.4);
    var elsewhere = example("图书馆", "上海市 · 闵行区", 121.5);
    assertTrue(plan.needsMore(List.of()));
    assertFalse(plan.needsMore(List.of(elsewhere, center)));
    assertEquals(List.of(center, elsewhere), plan.results());
  }

  @Test
  public void cityBoostRejectsWrongCityOnSecondarySearch() {
    PlaceTerms t = PlaceTerms.of("上海环球港", "", CITIES);
    var unrelated = example("上海环球金融中心", "上海市", 121.5);
    var good = example("环球港购物中心", "中国 · 上海市 · 普陀区", 121.4);
    var outside = example("环球港", "中国 · 江苏省 · 常州市", 119.2);
    assertFalse(t.goodPhotonMatch(List.of(unrelated)));
    assertEquals(List.of(good), t.supplement(List.of(outside, good, good)));
    assertTrue(t.goodPhotonMatch(List.of(good)));
    assertTrue(
        PlaceTerms.of("深圳湾科技生态园", "", CITIES)
            .goodPhotonMatch(List.of(example("深圳湾科技生态园", "深圳市", 113.95))));
    assertTrue(
        PlaceTerms.of("上海虹桥站", "", CITIES)
            .goodPhotonMatch(List.of(example("上海虹桥站", "上海市", 121.31))));
    var shortCity = PlaceTerms.of("西安钟楼", "", CITIES);
    assertTrue(shortCity.supplement(List.of(example("钟楼", "江西安福县", 114))).isEmpty());
  }

  @Test
  public void searchAndShareRequestsIdentifyTheCurrentApplication() {
    var search = PlaceSearchClient.buildRequest(PlaceSearchClient.townsUrl("乌镇"), false);
    var share = PlaceSearchClient.buildRequest(MapLinks.shortLink(SHORT), true);
    assertEquals("application/json", search.header("Accept"));
    assertEquals("text/html", share.header("Accept"));
    for (var request : List.of(search, share)) {
      assertTrue(request.header("User-Agent").startsWith("Locus/"));
      assertTrue(request.header("User-Agent").contains(BuildConfig.APPLICATION_ID));
      assertTrue(request.header("User-Agent").contains(BuildConfig.VERSION_NAME));
    }
  }

  @Test
  public void publicShortLinksAreIsolatedAndTrackingIsStripped() {
    String share = "北京体育大学（西门）\n高德地图：" + SHORT + "?utm_source=private 。";
    assertEquals(SHORT, MapLinks.shortLink(share).toString());
    assertNull(MapLinks.shortLink("上海虹桥站"));
    assertEquals(SHORT, MapLinks.shortLink(SHORT + "。").toString());
    assertEquals(SHORT, MapLinks.shortLink("打开（" + SHORT + "），去看看").toString());
    assertEquals(SHORT, MapLinks.shortLink("高德地图 " + SHORT + "，点击链接查看").toString());
    assertEquals(SHORT, MapLinks.shortLink(SHORT.replace("https:", "http:")).toString());
    for (String invalid :
        List.of(
            "https://surl.amap.com.evil.test/token",
            "https://user@surl.amap.com/token",
            "https://surl.amap.com@evil.test/abc",
            "https://example.org/" + SHORT,
            "https://surl.amap.com:444/xTeST",
            "https://surl.amap.com/a/b",
            SHORT + " " + SHORT,
            "https://surl.amap.com/../fake",
            "file://surl.amap.com/token",
            "https://surl.amap.com/foo%2Fsecret")) {
      assertThrows(invalid, IllegalArgumentException.class, () -> MapLinks.shortLink(invalid));
    }
  }

  @Test
  public void parsesAmapPlaceOrPinFromOneLocationHeaderLocally() {
    var point =
        MapLinks.redirect(
            "http://wb.amap.com/?p=B000A87E1F%2C40.023595%2C116.314179%2C西门%2C信息路48号%2C110000&src=anything");
    assertEquals("西门", point.name());
    assertEquals("信息路48号", point.address());
    assertEquals("116.314179, 40.023595", GCJ.format(point.point()));
    var pin = PlaceQuery.local("高德地图：https://wb.amap.com/?q=36.43068,115.995572,湖南路,371500", WGS);
    assertEquals("湖南路", pin.name());
    assertEquals("115.995572, 36.430680", GCJ.format(pin.point()));
    for (String bad :
        List.of(
            "https://wb.amap.com.evil.org/?q=35,116",
            "https://example.org",
            "file:///dev/null",
            "https://wb.amap.com/?p=id,91,116,name",
            "https://wb.amap.com/?q=31,121,a&q=30,122,b",
            "https://wb.amap.com/?q=0,0,empty",
            "https://wb.amap.com/?q=31,121,a&p=id,30,122,b",
            "https://wb.amap.com/?q=foo,121",
            "https://wb.amap.com/?q=30,181",
            "https://wb.amap.com/?p=id,31,122",
            "https://wb.amap.com/arbitrary?q=30,120",
            SHORT)) {
      assertThrows(bad, IllegalArgumentException.class, () -> MapLinks.redirect(bad));
    }
  }

  @Test
  public void cityAndKeywordQueriesKeepSecretsOutOfPublicServices() {
    var terms = PlaceTerms.of("M+K #02 & 3", "上海", CITIES);
    for (var url :
        List.of(
            PlaceSearchClient.photonUrl(PlaceSearchClient.DEFAULT_ENDPOINT, terms.original()),
            PlaceSearchClient.townsUrl(terms.keyword()))) {
      assertTrue(url.isHttps());
      assertTrue(
          url.queryParameterNames().stream()
              .noneMatch(Set.of("key", "ak", "lng", "lat", "center", "location")::contains));
      assertEquals(
          "M+K #02 & 3", url.queryParameter(url.host().equals("photon.komoot.io") ? "q" : "name"));
    }
  }

  @Test
  public void importedPlacesRejectAmbiguousCoordinatesAndHideBadFields() throws Exception {
    var error =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                PlaceQuery.local("https://api.map.baidu.com/marker?location=PRIVATE,121.12", GCJ));
    assertFalse(error.getMessage().contains("PRIVATE"));
    assertThrows(IllegalArgumentException.class, () -> PlaceQuery.local("分享位置 geo:31,121", GCJ));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            PlaceQuery.local(
                "https://api.map.baidu.com/marker?location=31,121&location=32,122", GCJ));
    assertThrows(
        IllegalArgumentException.class,
        () -> PlaceQuery.local("https://uri.amap.com/marker?position=121,31&position=122,32", GCJ));
    assertThrows(
        IllegalArgumentException.class, () -> MapLinks.extract("地".repeat(MapLinks.MAX_INPUT + 1)));
    assertTrue(
        PlaceResult.parseAmap(
                """
                {"status":1,"pois":[{"name":"未知","location":"0,0"}]}
                """)
            .isEmpty());
  }

  @Test
  public void domesticApisUseFixedHostsAndEncodeOnlyTheirOwnQuery() {
    var t = PlaceTerms.of("西门+南门 & 3", "上海", CITIES);
    var a = PlaceSearchClient.vendorUrl(Source.AMAP, t, "gaode");
    var b = PlaceSearchClient.vendorUrl(Source.BAIDU, t, "baidu");
    var q = PlaceSearchClient.vendorUrl(Source.TENCENT, t, "tencent");
    assertEquals("restapi.amap.com", a.host());
    assertEquals("api.map.baidu.com", b.host());
    assertEquals("apis.map.qq.com", q.host());
    assertEquals("gaode", a.queryParameter("key"));
    assertEquals("baidu", b.queryParameter("ak"));
    assertEquals("tencent", q.queryParameter("key"));
    assertNull(b.queryParameter("key"));
    assertEquals("gcj02ll", b.queryParameter("ret_coordtype"));
    assertEquals("1", q.queryParameter("get_subpois"));
    assertEquals("1", q.queryParameter("page_index"));
    for (var url : List.of(a, b, q)) {
      assertTrue(url.isHttps());
      assertEquals("上海", url.queryParameter("region"));
      assertNull(url.queryParameter("location"));
      assertEquals(
          "西门+南门 & 3", url.queryParameter(url == a ? "keywords" : url == b ? "query" : "keyword"));
    }
    var china = PlaceTerms.of("环球港", "", CITIES);
    assertNull(PlaceSearchClient.vendorUrl(Source.TENCENT, china, "x").queryParameter("region"));
    assertEquals(
        "全国", PlaceSearchClient.vendorUrl(Source.BAIDU, china, "x").queryParameter("region"));
    assertThrows(
        IllegalArgumentException.class,
        () -> PlaceSearchClient.vendorUrl(Source.PHOTON, china, "x"));
  }

  @Test
  public void baiduAndTencentUseReturnedGcjCoordinatesExactlyOnce() throws Exception {
    String baidu =
        """
{"status":0,"results":[null,{"name":"空","location":{}},{"name":"错误","location":{"lat":99,"lng":0}},
{"name":"天安门","province":"北京","city":"北京","area":"东城","address":"长安街","location":{"lat":39.910226,"lng":116.403714}}]}
""";
    String tencent =
        """
{"status":0,"data":[{"title":"天安门","district":"东城","location":{"lat":39.910226,"lng":116.403714}},
  {"title":"占位","location":{"lat":0,"lng":0}}, {"title":"无坐标"}],
  "sub_pois":[{"title":"东门","location":{"lat":39.919,"lng":116.419}}]}
""";
    var b = PlaceResult.parseBaidu(baidu);
    var q = PlaceResult.parseTencent(tencent);
    assertEquals(1, b.size());
    assertEquals(2, q.size());
    assertEquals("北京 · 东城 · 长安街", b.get(0).address());
    assertEquals("百度", b.get(0).source());
    assertEquals("腾讯", q.get(0).source());
    assertEquals("东门", q.get(1).name());
    assertEquals(b.get(0).point(), q.get(0).point());
    assertEquals(39.908823, b.get(0).point().latitude(), 0.000003);
    assertEquals("116.403714, 39.910226", GCJ.format(q.get(0).point()));
  }

  @Test
  public void errorsNeverEchoSecretsAndBaiduCitySummaryIsNotAPoint() throws Exception {
    String failure = "{\"status\":302,\"message\":\"SECRET/private?key=secret\"}";
    var b = assertThrows(IllegalArgumentException.class, () -> PlaceResult.parseBaidu(failure));
    var t = assertThrows(IllegalArgumentException.class, () -> PlaceResult.parseTencent(failure));
    for (var error : List.of(b, t)) {
      assertFalse(error.getMessage().toLowerCase(Locale.ROOT).contains("secret"));
      assertTrue(error.getMessage().contains("302"));
    }
    var hint =
        assertThrows(
            IllegalArgumentException.class,
            () ->
                PlaceResult.parseBaidu(
                    "{\"status\":0,\"result_type\":\"city_type\",\"results\":[{\"name\":\"北京\",\"num\":2}]}"));
    assertTrue(hint.getMessage().contains("城市"));
    assertThrows(JSONException.class, () -> PlaceResult.parseTencent("{\"status\":0}"));
    assertTrue(PlaceResult.parseBaidu("{\"status\":0,\"results\":[]}").isEmpty());
  }

  @Test
  public void townSearchUsesWgsAndHandlesNoMatches() throws Exception {
    var r =
        PlaceResult.parseTowns(
            """
{"results":[{"name":"乌镇","latitude":30.74536,"longitude":120.4851,"admin1":"浙江","admin2":"嘉兴市"},
  {"name":"错误","latitude":93,"longitude":121},null,{}]}
""");
    assertEquals(1, r.size());
    assertEquals(new Coordinate(30.74536, 120.4851), r.get(0).point());
    assertEquals("浙江 · 嘉兴市", r.get(0).address());
    assertTrue(PlaceResult.parseTowns("{\"generationtime_ms\":0.2}").isEmpty());
    assertThrows(JSONException.class, () -> PlaceResult.parseTowns("{\"error\":true}"));
    assertEquals("CN", PlaceSearchClient.townsUrl("乌镇").queryParameter("countryCode"));
  }

  @Test
  public void photonFallbackPrefersMatchingMallAndDoesNotKeepUnrelatedHit() {
    var plan = new PhotonMatches(PlaceTerms.of("上海环球港", "", CITIES));
    var wrong = example("上海环球金融中心", "中国 · 上海市", 121.50);
    var target = example("环球港购物中心", "中国 · 上海市 · 普陀区", 121.40);
    assertEquals("上海环球港", plan.nextQuery());
    assertTrue(plan.needsMore(List.of(wrong)));
    assertEquals(List.of(wrong), plan.results()); // first source is still usable if a retry fails
    assertEquals("环球港", plan.nextQuery());
    assertFalse(plan.needsMore(List.of(example("环球港", "常州市", 119.2), target)));
    assertEquals(List.of(target), plan.results());
  }

  @Test
  public void renamedPlaceIsRetainedAndUnqualifiedQueriesAreNotRetried() {
    var plan = new PhotonMatches(PlaceTerms.of("上海七宝万科广场", "", CITIES));
    assertTrue(plan.needsMore(List.of()));
    assertEquals("七宝万科广场", plan.nextQuery());
    var samePlace = example("七宝领展广场", "中国 · 上海市 · 闵行区", 121);
    assertFalse(plan.needsMore(List.of(samePlace)));
    assertEquals(List.of(samePlace), plan.results());
    var single = new PhotonMatches(PlaceTerms.of("万科广场", "", CITIES));
    assertFalse(single.needsMore(List.of()));
    assertEquals(List.of(), single.results());
  }

  @Test
  public void selectedCityCanTriggerSecondPassAndMissingBranchesStayEmpty() {
    var plan = new PhotonMatches(PlaceTerms.of("体育中心", "上海", CITIES));
    assertTrue(plan.needsMore(List.of(example("体育中心", "苏州市", 120))));
    assertEquals("上海 体育中心", plan.nextQuery());
    assertFalse(plan.needsMore(List.of(example("体育中心", "无锡市", 120))));
    assertTrue(plan.results().isEmpty());
    var normal = new PhotonMatches(PlaceTerms.of("上海虹桥站", "", CITIES));
    var place = example("上海虹桥站", "中国 · 上海市", 121);
    assertFalse(normal.needsMore(List.of(place)));
    assertEquals(List.of(place), normal.results());
  }

  @Test
  public void failedProviderKeepsMatchesAndLateDuplicateCannotReplaceThem() {
    List<String> history = new ArrayList<>();
    var batch =
        new PlaceSearchClient.Batch(
            EnumSet.of(Source.SYSTEM, Source.AMAP, Source.TENCENT),
            (results, warning, done) -> history.add(results.size() + " " + warning + " " + done));
    var p = example("图书馆", "上海市", 121);
    assertTrue(batch.accept(Source.AMAP, List.of(p), ""));
    batch.notifyResults();
    assertTrue(batch.accept(Source.SYSTEM, List.of(), "系统搜索超时"));
    batch.notifyResults();
    assertFalse(batch.accept(Source.SYSTEM, List.of(example("晚到", "南京市", 118)), ""));
    assertTrue(
        batch.accept(
            Source.TENCENT,
            List.of(example("图书馆", "上海市", 121.000002), example("图书馆", "上海市", 121.2)),
            ""));
    batch.notifyResults();
    assertEquals(List.of("1  false", "1 系统搜索超时 false", "2 系统搜索超时 true"), history);
    assertEquals(p, batch.results.get(0));
    assertFalse(batch.accept(Source.TENCENT, List.of(), "重复"));
  }

  @Test
  public void emptyResultsAreOnlyFinalWhenEverySourceHasFinished() {
    List<String> history = new ArrayList<>();
    var batch =
        new PlaceSearchClient.Batch(
            EnumSet.of(Source.SYSTEM, Source.PHOTON),
            (results, error, done) -> history.add(error + " " + done));
    assertTrue(batch.accept(Source.SYSTEM, List.of(), "手机未提供系统搜索"));
    batch.notifyResults();
    assertTrue(history.isEmpty());
    assertTrue(batch.accept(Source.PHOTON, List.of(), ""));
    batch.notifyResults();
    assertEquals(List.of("手机未提供系统搜索 true"), history);
  }

  @Test
  public void searchAlwaysIncludesFreeSourcesAndOnlyConfiguredMapServices() {
    var base = EnumSet.of(Source.SYSTEM, Source.PHOTON, Source.TOWNS);
    assertEquals(base, Source.plan(Set.of()));
    var expected = base.clone();
    expected.addAll(EnumSet.of(Source.AMAP, Source.TENCENT));
    assertEquals(expected, Source.plan(Set.of(Source.AMAP, Source.TENCENT)));
    assertEquals(
        EnumSet.allOf(Source.class),
        Source.plan(Set.of(Source.AMAP, Source.TENCENT, Source.BAIDU)));
    assertEquals(6, Source.values().length);
    assertEquals("amap_web_secret", SearchKey.entry(Source.AMAP));
    assertEquals("locus.amap.web", SearchKey.alias(Source.AMAP));
    assertNotEquals(SearchKey.alias(Source.TENCENT), SearchKey.alias(Source.BAIDU));
    assertThrows(IllegalArgumentException.class, () -> SearchKey.alias(Source.PHOTON));
  }
}
