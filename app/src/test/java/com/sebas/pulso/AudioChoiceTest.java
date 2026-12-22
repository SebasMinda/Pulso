package com.sebas.pulso;

import static org.junit.Assert.*;

import java.io.IOException;
import java.util.*;
import org.junit.Test;
import org.schabi.newpipe.extractor.MediaFormat;
import org.schabi.newpipe.extractor.stream.AudioStream;

/** Comprueba que se conserve la calidad aunque cambie la dirección de descarga. */
public class AudioChoiceTest {
  private AudioStream audio(String id, String url, int rate, String track) {
    return new AudioStream.Builder()
        .setId(id)
        .setContent(url, true)
        .setMediaFormat(MediaFormat.M4A)
        .setAverageBitrate(rate)
        .setAudioTrackId(track)
        .build();
  }

  @Test
  public void qualitySurvivesExpiredDownloadAddress() throws Exception {
    AudioStream old = audio("140", "https://old", 128, "original");
    AudioChoice c = AudioChoice.fromJson(AudioChoice.of(old).json());
    AudioStream fresh = audio("140", "https://new", 128, "original");
    assertSame(fresh, c.resolve(Arrays.asList(fresh)));
  }

  @Test(expected = IOException.class)
  public void neverSilentlyDowngradesOrChangesLanguage() throws Exception {
    AudioChoice.of(audio("140", "https://old", 128, "original"))
        .resolve(
            Arrays.asList(
                audio("139", "https://new", 64, "original"),
                audio("140", "https://new", 128, "dubbed")));
  }

  @Test
  public void displaysHighestBitrateFirstWithoutDuplicateFormats() {
    AudioStream a = audio("140", "https://a", 128, "");
    AudioStream b = audio("139", "https://b", 64, "");
    List<AudioStream> options = AudioChoice.available(Arrays.asList(b, a, a));
    assertEquals(2, options.size());
    assertSame(a, options.get(0));
  }

  @Test public void usesStreamRateBeforeFormatEstimate() {
    assertEquals(137650, AudioChoice.rate(137650, 160));
    assertEquals(160000, AudioChoice.rate(-1, 160));
  }

  @Test public void automaticUpgradeKeepsTrackAndManualSelection() throws Exception {
    AudioStream old = audio("140", "https://old", 128, "original");
    AudioStream better = audio("141", "https://better", 256, "original");
    AudioStream dub = audio("other", "https://dub", 320, "dub");
    List<AudioStream> fresh = Arrays.asList(dub, old, better);
    AudioChoice restored = AudioChoice.fromJson(AudioChoice.maximum(old).json());
    assertSame(better, restored.resolve(fresh));
    assertSame(old, AudioChoice.of(old).resolve(fresh));
  }

  @Test(expected = IOException.class)
  public void maximumDoesNotReplaceMissingTrackWithLowerFormat() throws Exception {
    AudioChoice.maximum(audio("141", "https://old", 256, "original"))
        .resolve(Collections.singletonList(audio("140", "https://low", 128, "original")));
  }
}
