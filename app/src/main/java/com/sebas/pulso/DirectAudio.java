package com.sebas.pulso;

import java.net.URI;
import java.util.Locale;
import java.util.Arrays;
import java.util.List;

/** Enlaces HTTPS que entregan audio directamente, sin un servicio de extracción. */
final class DirectAudio {
  private static final List<String> FORMATS = Arrays.asList("mp3", "m4a", "webm", "flac", "wav", "ogg", "opus");

  private DirectAudio() {}

  static String suffix(String url) {
    try {
      URI uri = URI.create(url);
      if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
          || uri.getUserInfo() != null || uri.getFragment() != null) return "";
      String path = uri.getPath();
      int dot = path.lastIndexOf('.');
      if (dot < 0) return "";
      String extension = path.substring(dot + 1).toLowerCase(Locale.ROOT);
      return FORMATS.contains(extension) ? extension : "";
    } catch (RuntimeException e) {
      return "";
    }
  }

  static boolean supports(String url) {
    return !suffix(url).isEmpty();
  }

  static String title(String url) {
    String path = URI.create(url).getPath();
    String filename = path.substring(path.lastIndexOf('/') + 1);
    return filename.substring(0, filename.lastIndexOf('.'));
  }

  static AudioChoice choice(String url) {
    String suffix = suffix(url);
    return new AudioChoice("direct", suffix, "", 0, suffix.toUpperCase(Locale.ROOT) + " · original");
  }
}
