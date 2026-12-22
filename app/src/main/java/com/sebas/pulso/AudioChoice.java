package com.sebas.pulso;

import java.io.IOException;
import java.util.*;
import org.json.*;
import org.schabi.newpipe.extractor.stream.AudioStream;

/** Guarda la calidad elegida, sin guardar la dirección temporal de descarga que puede caducar. */
public final class AudioChoice {
  public final String id, suffix, trackId, label;
  public final int bitrate;

  private final boolean automatic;
  private final int selectedBps;

  private static String safe(String s) {
    return s == null ? "" : s;
  }

  public AudioChoice(String id, String suffix, String trackId, int bitrate, String label) {
    this(id, suffix, trackId, bitrate, label, false, 0);
  }

  private AudioChoice(String id, String suffix, String trackId, int bitrate, String label,
      boolean automatic, int selectedBps) {
    this.automatic = automatic;
    this.selectedBps = selectedBps;
    this.id = safe(id);
    this.suffix = suffix;
    this.trackId = safe(trackId);
    this.bitrate = bitrate;
    this.label = label;
  }

  // YouTube informa bits/s por archivo. El promedio del formato está en kbit/s.
  static int rate(int reported, int nominal) {
    return reported > 0 ? reported : Math.max(0, nominal) * 1000;
  }

  private static int bps(AudioStream stream) {
    return rate(stream.getBitrate(), stream.getAverageBitrate());
  }

  public static AudioChoice maximum(AudioStream stream) {
    AudioChoice c = of(stream);
    return new AudioChoice(c.id, c.suffix, c.trackId, c.bitrate, "Máxima · " + c.label,
        true, bps(stream));
  }

  // Extrae los datos del formato y prepara el texto que verá el usuario.
  public static AudioChoice of(AudioStream s) {
    String label =
        s.getFormat().getName()
            + " · "
            + (bps(s) > 0 ? Math.round(bps(s) / 1000.0) + " kb/s" : "tasa no indicada");
    if (s.getAudioTrackName() != null && !s.getAudioTrackName().isEmpty())
      label += " · " + s.getAudioTrackName();
    return new AudioChoice(
        s.getId(), s.getFormat().getSuffix(), s.getAudioTrackId(), s.getAverageBitrate(), label);
  }

  // Comprueba formato, pista de audio y bitrate con la elección guardada.
  public boolean matches(AudioStream s) {
    return s.getFormat() != null
        && id.equals(safe(s.getId()))
        && suffix.equals(s.getFormat().getSuffix())
        && trackId.equals(safe(s.getAudioTrackId()))
        && bitrate == s.getAverageBitrate();
  }

  // Busca una dirección nueva para la misma calidad; avisa si dejó de estar disponible.
  public AudioStream resolve(List<AudioStream> streams) throws IOException {
    AudioStream best = null;
    for (AudioStream s : streams) {
      if (!automatic && matches(s)) return s;
      if (automatic && trackId.equals(safe(s.getAudioTrackId()))
          && (matches(s) || bps(s) >= selectedBps)
          && (best == null || bps(s) > bps(best))) best = s;
    }
    if (best != null) return best;
    throw new IOException(
        "La calidad elegida ya no está disponible. Pulsa Calidad para elegir otra.");
  }

  // Convierte la calidad a JSON para guardarla.
  public JSONObject json() throws JSONException {
    return new JSONObject()
        .put("id", id)
        .put("suffix", suffix)
        .put("trackId", trackId)
        .put("bitrate", bitrate)
        .put("automatic", automatic)
        .put("selectedBps", selectedBps)
        .put("label", label);
  }

  // Recupera la calidad guardada.
  public static AudioChoice fromJson(JSONObject o) throws JSONException {
    return new AudioChoice(
        o.getString("id"),
        o.getString("suffix"),
        o.optString("trackId", ""),
        o.getInt("bitrate"),
        o.getString("label"), o.optBoolean("automatic", false), o.optInt("selectedBps", 0));
  }

  // Filtra M4A y WebM descargables, elimina duplicados y ordena por bitrate.
  public static List<AudioStream> available(List<AudioStream> input) {
    List<AudioStream> out = new ArrayList<>();
    Map<String, AudioStream> seen = new LinkedHashMap<>();
    for (AudioStream s : input)
      if (s.isUrl()
          && s.getFormat() != null
          && (s.getFormat().getSuffix().equals("m4a")
              || s.getFormat().getSuffix().equals("webm"))) {
        AudioChoice c = of(s);
        String key = c.id + "\n" + c.suffix + "\n" + c.trackId + "\n" + c.bitrate;
        AudioStream previous = seen.get(key);
        if (previous == null || bps(s) > bps(previous)) seen.put(key, s);
      }
    out.addAll(seen.values());
    out.sort((a, b) -> Integer.compare(bps(b), bps(a)));
    return out;
  }
}
