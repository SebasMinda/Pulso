package com.sebas.pulso;

import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.stream.AudioStream;
import org.schabi.newpipe.extractor.stream.StreamInfo;

/** Comparte la consulta en curso con Siguiente. Solo guarda enlaces temporales en memoria. */
final class StreamResolver {
  static final class Source {
    final String address;
    final Track details;

    Source(String address, Track details) {
      this.address = address;
      this.details = details;
    }
  }

  interface Lookup {
    Source resolve(Track track) throws Exception;
  }

  private static final class Entry {
    final long created = System.nanoTime();
    final CompletableFuture<Source> result = new CompletableFuture<>();
    Future<?> job;
  }

  private final Map<String, Entry> entries = new LinkedHashMap<>(8, .75f, true);
  private final ExecutorService workers = Executors.newFixedThreadPool(3);
  private final Lookup lookup;

  StreamResolver() {
    this(StreamResolver::extract);
  }

  StreamResolver(Lookup lookup) {
    this.lookup = lookup;
  }

  // El servicio invoca estos métodos únicamente en el hilo principal.
  CompletableFuture<Source> get(Track track) {
    String key = track.sourceUrl;
    Entry old = entries.get(key);
    if (old != null && !old.result.isCompletedExceptionally()
        && System.nanoTime() - old.created < TimeUnit.MINUTES.toNanos(3)) return old.result;
    forget(key);
    while (entries.size() >= 5) forget(entries.keySet().iterator().next());
    Entry entry = new Entry();
    entries.put(key, entry);
    entry.job = workers.submit(() -> {
      try {
        entry.result.complete(lookup.resolve(track));
      } catch (Exception e) {
        entry.result.completeExceptionally(e);
      }
    });
    return entry.result;
  }

  void retainPending(String active) {
    for (String key : new ArrayList<>(entries.keySet()))
      if (!key.equals(active) && !entries.get(key).result.isDone()) forget(key);
  }

  void forget(String key) {
    Entry entry = entries.remove(key);
    if (entry != null) {
      entry.job.cancel(true);
      entry.result.cancel(false);
    }
  }

  void close() {
    for (String key : new ArrayList<>(entries.keySet())) forget(key);
    workers.shutdownNow();
  }

  private static Source extract(Track track) throws Exception {
    if (DirectAudio.supports(track.sourceUrl)) return new Source(track.sourceUrl, track);
    StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, track.sourceUrl);
    List<AudioStream> streams = AudioChoice.available(info.getAudioStreams());
    if (streams.isEmpty()) throw new IOException("No hay audio compatible.");
    String cover = info.getThumbnails().isEmpty() ? track.cover
        : info.getThumbnails().get(info.getThumbnails().size() - 1).getUrl();
    Track details = new Track(info.getName(), track.uri, cover, info.getUploaderName(), track.sourceUrl);
    return new Source(streams.get(0).getContent(), details);
  }
}
