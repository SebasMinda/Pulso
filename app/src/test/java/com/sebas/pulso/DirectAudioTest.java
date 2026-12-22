package com.sebas.pulso;

import static org.junit.Assert.*;
import java.util.Collections;
import org.junit.Test;

public class DirectAudioTest {
  @Test public void detectsSecureMediaLinks() {
    assertTrue(DirectAudio.supports("https://example.org/Song%20One.MP3?token=abc"));
    assertEquals("mp3", DirectAudio.suffix("https://example.org/Song%20One.MP3?token=abc"));
    assertEquals("Song One", DirectAudio.title("https://example.org/Song%20One.MP3?token=abc"));
    assertFalse(DirectAudio.supports("http://example.org/a.mp3"));
    assertFalse(DirectAudio.supports("https://example.org/watch?v=a.mp3"));
    assertFalse(DirectAudio.supports("https://example.org@evil.org/a.mp3"));
  }

  @Test public void remembersAnAlreadyDownloadedDirectSource() {
    String url = "https://example.org/song.wav";
    Track old = new Track("Canción", "file:///music/test.wav", "", "", url);
    DownloadQueue.Entry entry = new DownloadQueue.Entry(url, "Canción", "", "", DirectAudio.choice(url));
    assertTrue(SongDuplicates.find(Collections.singletonList(old), SongDuplicates.candidate(entry)).exact);
    assertEquals("wav", entry.quality.suffix);
  }
}
