package com.sebas.pulso;

import static org.junit.Assert.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;

public class StreamResolverTest {
  private final Track song = new Track("Uno", "a", "", "", "a");

  @Test public void nextSharesLookupAndRetryGetsFreshUrl() throws Exception {
    AtomicInteger requests = new AtomicInteger();
    StreamResolver resolver = new StreamResolver(t ->
        new StreamResolver.Source("url" + requests.incrementAndGet(), t));
    try {
      CompletableFuture<StreamResolver.Source> next = resolver.get(song);
      resolver.retainPending("a");
      assertSame(next, resolver.get(song));
      assertEquals("url1", next.get(2, TimeUnit.SECONDS).address);
      resolver.forget("a");
      assertEquals("url2", resolver.get(song).get(2, TimeUnit.SECONDS).address);
    } finally {
      resolver.close();
    }
  }

  @Test public void changeCancelsObsoleteLookup() throws Exception {
    CountDownLatch wait = new CountDownLatch(1);
    StreamResolver resolver = new StreamResolver(t -> {
      wait.await();
      return new StreamResolver.Source("url", t);
    });
    try {
      CompletableFuture<?> old = resolver.get(song);
      resolver.retainPending("another");
      assertTrue(old.isCompletedExceptionally());
    } finally {
      wait.countDown();
      resolver.close();
    }
  }
}
