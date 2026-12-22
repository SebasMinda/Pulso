package com.sebas.pulso;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import okhttp3.*;
import org.schabi.newpipe.extractor.downloader.Downloader;
import org.schabi.newpipe.extractor.downloader.Request;
import org.schabi.newpipe.extractor.downloader.Response;

/** Adapta las peticiones de NewPipe a OkHttp para consultar videos y formatos de audio. */
public final class Net extends Downloader {
  static final OkHttpClient CLIENT =
      new OkHttpClient.Builder()
          .connectTimeout(20, TimeUnit.SECONDS)
          .readTimeout(45, TimeUnit.SECONDS)
          .build();

  // Envía la petición con OkHttp y devuelve a NewPipe el texto, las cabeceras y el estado.
  @Override
  public Response execute(Request req) throws IOException {
    okhttp3.Request.Builder b =
        new okhttp3.Request.Builder().url(req.url());
    // Conserva las cabeceras reales que pide el extractor (sin duplicar User-Agent).
    boolean hasAgent = req.headers().keySet().stream().anyMatch(k -> k.equalsIgnoreCase("User-Agent"));
    if (!hasAgent) b.header("User-Agent", "Pulso/" + BuildConfig.VERSION_NAME);
    req.headers().forEach((k, vs) -> vs.forEach(v -> b.addHeader(k, v)));
    byte[] data = req.dataToSend();
    b.method(
        req.httpMethod(),
        data == null ? null : RequestBody.create(data, MediaType.parse("application/json")));
    try (okhttp3.Response r = CLIENT.newCall(b.build()).execute()) {
      return new Response(
          r.code(),
          r.message(),
          r.headers().toMultimap(),
          r.body() == null ? "" : r.body().string(),
          r.request().url().toString());
    }
  }
}
