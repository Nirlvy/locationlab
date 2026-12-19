package dev.nirlvy.locationlab;

import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import dev.nirlvy.locationlab.PlaceSearchClient.Source;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Credentials have separate Android Keystore aliases. Keep existing Amap credentials readable. */
final class SearchKey {
  private final String entry, alias;
  private static final String PROVIDER = "AndroidKeyStore";
  private final SharedPreferences prefs;

  private static String prefix(Source source) {
    return switch (source) {
      case AMAP -> "amap";
      case BAIDU -> "baidu";
      case TENCENT -> "tencent";
      default -> throw new IllegalArgumentException("这个来源无需密钥");
    };
  }

  static String entry(Source source) {
    return prefix(source) + "_web_secret";
  }

  static String alias(Source source) {
    return "locationlab." + prefix(source) + ".web";
  }

  SearchKey(SharedPreferences prefs, Source source) {
    this.prefs = prefs;
    entry = entry(source);
    alias = alias(source);
  }

  boolean configured() {
    return prefs.contains(entry);
  }

  void clear() {
    prefs.edit().remove(entry).apply();
  }

  private SecretKey key(boolean create) throws GeneralSecurityException, IOException {
    KeyStore store = KeyStore.getInstance(PROVIDER);
    store.load(null);
    if (store.containsAlias(alias)) return (SecretKey) store.getKey(alias, null);
    if (!create) throw new GeneralSecurityException("Missing key");
    KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER);
    generator.init(
        new KeyGenParameterSpec.Builder(
                alias, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build());
    return generator.generateKey();
  }

  void save(String value) throws GeneralSecurityException, IOException {
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(Cipher.ENCRYPT_MODE, key(true));
    byte[] encrypted = cipher.doFinal(value.getBytes(StandardCharsets.UTF_8));
    prefs
        .edit()
        .putString(
            entry,
            Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP)
                + "."
                + Base64.encodeToString(encrypted, Base64.NO_WRAP))
        .apply();
  }

  String read() throws GeneralSecurityException, IOException {
    String[] pair = prefs.getString(entry, "").split("\\.", -1);
    if (pair.length != 2) throw new GeneralSecurityException("Missing credential");
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(
        Cipher.DECRYPT_MODE,
        key(false),
        new GCMParameterSpec(128, Base64.decode(pair[0], Base64.NO_WRAP)));
    return new String(
        cipher.doFinal(Base64.decode(pair[1], Base64.NO_WRAP)), StandardCharsets.UTF_8);
  }
}
