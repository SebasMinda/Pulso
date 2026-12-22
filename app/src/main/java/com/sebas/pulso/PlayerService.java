package com.sebas.pulso;

import android.app.*;
import android.content.*;
import android.graphics.Bitmap;
import android.media.*;
import android.media.session.*;
import android.net.Uri;
import android.os.*;
import java.util.*;
import androidx.media3.common.MediaItem;
import androidx.media3.common.Player;
import androidx.media3.common.PlaybackException;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.DefaultLoadControl;

/** Reproduce canciones en segundo plano y ofrece controles en la notificación de Android. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public class PlayerService extends Service {
  public static PlayerService instance;
  public final ArrayList<Track> queue = new ArrayList<>();
  private MediaPlayer player;
  private final ArrayList<Track> libraryQueue = new ArrayList<>();
  private final StreamResolver resolver = new StreamResolver();
  private ExoPlayer remote;
  private int generation;
  private boolean retried;
  private int resumeAt;
  private final Runnable timeout = this::recoverStream;
  private final Handler main = new Handler(Looper.getMainLooper());

  private boolean online, playWhenReady;
  private boolean destroyed;
  private MediaSession session;
  private AudioManager audio;
  private AudioFocusRequest focus;
  private String artworkKey = "";
  private Bitmap artwork;
  private final ShuffleOrder shuffled = new ShuffleOrder();
  private boolean shuffle;
  private int index = -1;
  private boolean preparing = false;
  public String error = "";

  public class LocalBinder extends Binder {
    public PlayerService get() {
      return PlayerService.this;
    }
  }

  // Prepara el audio, la sesión multimedia y el canal de notificaciones.
  @Override
  public void onCreate() {
    super.onCreate();
    instance = this;
    shuffle = getSharedPreferences("playback", 0).getBoolean("shuffle", false);
    getSystemService(NotificationManager.class)
        .createNotificationChannel(
            new NotificationChannel("player", "Reproducción", NotificationManager.IMPORTANCE_LOW));
    audio = (AudioManager) getSystemService(AUDIO_SERVICE);
    AudioAttributes attrs =
        new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build();
    focus =
        new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener(
                change -> {
                  if (change == AudioManager.AUDIOFOCUS_LOSS
                      || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause();
                  if (remote != null)
                    remote.setVolume(change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ? .2f : 1f);
                  if (player != null)
                    player.setVolume(
                        change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ? 0.2f : 1f,
                        change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK ? 0.2f : 1f);
                })
            .build();
    session = new MediaSession(this, "Pulso");
    session.setCallback(
        new MediaSession.Callback() {
          @Override
          public void onPlay() {
            resume();
          }

          @Override
          public void onPause() {
            pause();
          }

          @Override
          public void onSkipToNext() {
            next();
          }

          @Override
          public void onSkipToPrevious() {
            previous();
          }

          @Override
          public void onSeekTo(long pos) {
            seek((int) pos);
          }
        });
    session.setActive(true);
    registerReceiver(noisy, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
  }

  private final BroadcastReceiver noisy =
      new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
          pause();
        }
      };

  @Override
  public IBinder onBind(Intent i) {
    return new LocalBinder();
  }

  // Recibe las acciones de los controles de la notificación.
  @Override
  public int onStartCommand(Intent i, int flags, int id) {
    if (i != null && i.getAction() != null)
      switch (i.getAction()) {
        case "toggle":
          toggle();
          break;
        case "next":
          next();
          break;
        case "prev":
          previous();
          break;
      }
    return START_NOT_STICKY;
  }

  private List<String> urls() {
    List<String> ids = new ArrayList<>();
    for (Track t : queue) ids.add(t.uri);
    return ids;
  }

  private void resetShuffle() {
    shuffled.reset(urls(), currentTrack() == null ? null : currentTrack().uri);
  }

  public boolean shuffleEnabled() {
    return shuffle;
  }

  // Guarda el modo aleatorio y reinicia su orden.
  public void setShuffle(boolean enabled) {
    shuffle = enabled;
    getSharedPreferences("playback", 0).edit().putBoolean("shuffle", enabled).apply();
    resetShuffle();
    update();
  }

  // Actualiza la lista conservando la canción actual si todavía existe.
  public void setQueue(List<Track> tracks) {
    libraryQueue.clear();
    libraryQueue.addAll(tracks);
    if (online) return; // Una descarga no interrumpe la canción en línea.
    replaceQueue(tracks);
  }

  private void replaceQueue(List<Track> tracks) {
    List<String> before = urls();
    String current = currentTrack() == null ? null : currentTrack().uri;
    queue.clear();
    queue.addAll(tracks);
    index = -1;
    if (current != null)
      for (int n = 0; n < queue.size(); n++)
        if (queue.get(n).uri.equals(current)) {
          index = n;
          break;
        }
    if (!before.equals(urls())) resetShuffle();
  }

  public boolean isOnline() {
    return online && currentTrack() != null;
  }

  public boolean isPreparing() {
    return preparing;
  }

  public boolean willPlay() {
    return preparing || remote != null ? playWhenReady : playing();
  }

  /** La cola de resultados es temporal y no se guarda como biblioteca local. */
  public void playOnline(List<Track> results, int selected) {
    online = true;
    replaceQueue(results);
    playInternal(selected, true);
  }

  public Track currentTrack() {
    return index >= 0 && index < queue.size() ? queue.get(index) : null;
  }

  // Fuerza a recargar la portada local de la notificación.
  public void refreshArtwork() {
    artworkKey = "";
    update();
  }

  public String title() {
    return index >= 0 && index < queue.size() ? queue.get(index).title : "Elige una canción";
  }

  public boolean playing() {
    if (remote != null) return remote.isPlaying();
    return player != null && !preparing && player.isPlaying();
  }

  /** Permite visualizar solo este audio. Cero impide capturar la mezcla general del teléfono. */
  public int audioSessionId() {
    if (remote != null) return Math.max(0, remote.getAudioSessionId());
    return player != null && !preparing ? player.getAudioSessionId() : 0;
  }

  public int duration() {
    if (remote != null) return (int) Math.max(0L, remote.getDuration());
    return player != null && !preparing ? player.getDuration() : 0;
  }

  public int position() {
    if (remote != null) return (int) remote.getCurrentPosition();
    return player != null && !preparing ? player.getCurrentPosition() : 0;
  }

  // Cambia la posición del audio cuando el reproductor ya está preparado.
  public void seek(int p) {
    if (remote != null && remote.isCurrentMediaItemSeekable()) {
      resumeAt = Math.max(0, p);
      remote.seekTo(resumeAt);
      if (preparing) armTimeout();
      update();
    } else if (player != null && !preparing) player.seekTo(p);
  }

  public boolean canSeek() {
    return remote != null ? remote.isCurrentMediaItemSeekable() : player != null && !preparing;
  }

  public void play(int n) {
    if (online) {
      online = false;
      replaceQueue(libraryQueue);
    }
    playInternal(n, true);
  }

  // Abre el archivo y prepara el audio sin bloquear; informa si falla.
  private void playInternal(int n, boolean selected) {
    if (n < 0 || n >= queue.size()) return;
    if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
      failCurrent("Otra aplicación está usando el audio.");
      return;
    }
    releaseRemote();
    resolver.retainPending(online ? queue.get(n).sourceUrl : "");
    if (player != null) player.release();
    player = null;
    index = n;
    if (selected) resetShuffle();
    preparing = true;
    playWhenReady = true;
    error = "";
    final Track track = queue.get(index);
    if (online) {
      retried = false;
      resumeAt = 0;
      startRemote(track);
      return;
    }
    final MediaPlayer pending = new MediaPlayer();
    player = pending;
    pending.setAudioAttributes(
        new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build());
    pending.setOnPreparedListener(
        p -> {
          if (p != player) return;
          preparing = false;
          if (playWhenReady) p.start();
          update();
        });
    pending.setOnCompletionListener(
        p -> {
          if (p != player) return;
          if (shuffle || index + 1 < queue.size()) next();
          else pause();
        });
    pending.setOnErrorListener(
        (p, w, e) -> {
          if (p == player) failCurrent("No se pudo reproducir este archivo.");
          return true;
        });
    try {
      pending.setDataSource(this, Uri.parse(track.uri));
      update();
      pending.prepareAsync();
    } catch (Exception e) {
      failCurrent("No se puede abrir el archivo. Vuelve a importarlo.");
    }
  }

  private void armTimeout() {
    main.removeCallbacks(timeout);
    if (playWhenReady) main.postDelayed(timeout, 15000);
  }

  // Media3 mantiene un búfer de audio y busca la posición solicitada en el archivo remoto.
  private void startRemote(Track track) {
    preparing = true;
    int token = ++generation;
    armTimeout();
    update();
    resolver.get(track).whenComplete((source, failure) -> main.post(() -> {
      if (destroyed || token != generation) return;
      if (failure != null) {
        failCurrent("No se pudo obtener el audio. Pulsa Reproducir para reintentar.");
        return;
      }
      queue.set(index, source.details);
      DefaultLoadControl buffer = new DefaultLoadControl.Builder()
          .setBufferDurationsMs(10000, 40000, 650, 1200)
          .setBackBuffer(15000, false).build();
      remote = new ExoPlayer.Builder(this).setLoadControl(buffer).build();
      remote.addListener(new Player.Listener() {
        @Override public void onPlaybackStateChanged(int state) {
          if (token != generation) return;
          if (state == Player.STATE_BUFFERING) {
            preparing = true;
            armTimeout();
          } else if (state == Player.STATE_READY) {
            preparing = false;
            main.removeCallbacks(timeout);
            if (playWhenReady && !shuffle && index + 1 < queue.size())
              resolver.get(queue.get(index + 1));
          } else if (state == Player.STATE_ENDED) {
            preparing = false;
            main.removeCallbacks(timeout);
            if (shuffle || index + 1 < queue.size()) next();
            else pause();
            return;
          }
          update();
        }

        @Override public void onIsPlayingChanged(boolean playing) {
          if (token == generation) update();
        }

        @Override public void onPlayerError(PlaybackException error) {
          int last = position();
          main.post(() -> {
            if (token != generation) return;
            resumeAt = last;
            recoverStream();
          });
        }
      });
      remote.setMediaItem(MediaItem.fromUri(source.address), resumeAt);
      remote.setPlayWhenReady(playWhenReady);
      remote.prepare();
    }));
  }

  // Un único intento de recuperación conserva tanto la posición como la pausa.
  private void recoverStream() {
    if (!isOnline() || destroyed) return;
    Track track = currentTrack();
    if (remote != null && position() > 0) resumeAt = position();
    releaseRemote();
    resolver.forget(track.sourceUrl);
    if (retried) {
      failCurrent("El audio no respondió. Pulsa Reproducir para reintentar.");
      return;
    }
    retried = true;
    startRemote(track);
  }

  private void releaseRemote() {
    generation++;
    main.removeCallbacks(timeout);
    if (remote != null) remote.release();
    remote = null;
  }

  private void failCurrent(String message) {
    releaseRemote();
    preparing = false;
    playWhenReady = false;
    error = message;
    if (player != null) player.release();
    player = null;
    audio.abandonAudioFocusRequest(focus);
    session.setPlaybackState(new PlaybackState.Builder()
        .setState(PlaybackState.STATE_ERROR, 0, 0f).setErrorMessage(message).build());
    stopForeground(STOP_FOREGROUND_REMOVE);
  }

  public void toggle() {
    if (willPlay()) pause();
    else resume();
  }

  // Reanuda la música o elige una canción si aún no hay un reproductor.
  public void resume() {
    if (remote != null || (online && preparing)) {
      if (audio.requestAudioFocus(focus) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return;
      playWhenReady = true;
      if (remote != null) {
        if (remote.getPlaybackState() == Player.STATE_ENDED) remote.seekTo(0);
        remote.play();
      }
      if (preparing) armTimeout();
      update();
      return;
    }
    if (player == null) {
      if (!queue.isEmpty()) {
        if (shuffle) next();
        else playInternal(Math.max(index, 0), true);
      }
      return;
    }
    if (audio.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
      playWhenReady = true;
      if (!preparing) player.start();
      update();
    }
  }

  // Pausa el audio y actualiza los controles.
  public void pause() {
    playWhenReady = false;
    main.removeCallbacks(timeout);
    if (remote != null) remote.pause();
    if (player != null && !preparing && player.isPlaying()) player.pause();
    update();
  }

  private void playUri(String uri) {
    if (uri != null)
      for (int n = 0; n < queue.size(); n++)
        if (queue.get(n).uri.equals(uri)) {
          playInternal(n, false);
          return;
        }
  }

  // Avanza según el orden normal o el modo aleatorio.
  public void next() {
    if (!queue.isEmpty()) {
      if (shuffle) playUri(shuffled.next());
      else playInternal((index + 1) % queue.size(), false);
    }
  }

  // Reinicia la canción si lleva más de tres segundos; en otro caso vuelve a la anterior.
  public void previous() {
    if (position() > 3000) seek(0);
    else skipPrevious();
  }

  // Cambia directamente a la canción anterior, incluido el historial aleatorio.
  public void skipPrevious() {
    if (!queue.isEmpty()) {
      if (shuffle) playUri(shuffled.previous());
      else playInternal((index - 1 + queue.size()) % queue.size(), false);
    }
  }

  private PendingIntent action(String a) {
    return PendingIntent.getService(
        this,
        a.hashCode(),
        new Intent(this, PlayerService.class).setAction(a),
        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
  }

  // Sincroniza título, portada, estado y botones con Android y la notificación.
  private void update() {
    if (player == null && remote == null && !preparing) return;
    Track track = currentTrack();
    String key = track == null ? "empty" : track.uri + "\n" + track.cover;
    if (!key.equals(artworkKey)) {
      artworkKey = key;
      artwork = CoverArt.cached(this, track);
    }
    session.setMetadata(
        new MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title())
            .putString(MediaMetadata.METADATA_KEY_ARTIST, track == null ? "" : track.artist)
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artwork)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, duration())
            .build());
    session.setPlaybackState(
        new PlaybackState.Builder()
            .setActions(
                PlaybackState.ACTION_PLAY
                    | PlaybackState.ACTION_PAUSE
                    | PlaybackState.ACTION_SKIP_TO_NEXT
                    | PlaybackState.ACTION_SKIP_TO_PREVIOUS
                    | PlaybackState.ACTION_SEEK_TO)
            .setState(
                preparing && playWhenReady ? PlaybackState.STATE_BUFFERING
                    : playing() ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                position(), playing() ? 1 : 0)
            .build());
    Notification n =
        new Notification.Builder(this, "player")
            .setSmallIcon(com.sebas.pulso.R.drawable.icon)
            .setContentTitle(title())
            .setContentText(preparing ? "Cargando audio…" : isOnline() ? "Pulso · En línea" : "Pulso · Biblioteca")
            .setLargeIcon(artwork)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE))
            .addAction(
                new Notification.Action.Builder(
                        android.R.drawable.ic_media_previous, "Anterior", action("prev"))
                    .build())
            .addAction(
                new Notification.Action.Builder(
                        willPlay()
                            ? android.R.drawable.ic_media_pause
                            : android.R.drawable.ic_media_play,
                        willPlay() ? "Pausar" : "Reproducir",
                        action("toggle"))
                    .build())
            .addAction(
                new Notification.Action.Builder(
                        android.R.drawable.ic_media_next, "Siguiente", action("next"))
                    .build())
            .setStyle(
                new Notification.MediaStyle()
                    .setMediaSession(session.getSessionToken())
                    .setShowActionsInCompactView(0, 1, 2))
            .setOnlyAlertOnce(true)
            .setOngoing(willPlay())
            .build();
    startForeground(1, n);
  }

  // Libera el reproductor, el control del audio y la sesión multimedia.
  @Override
  public void onDestroy() {
    destroyed = true;
    releaseRemote();
    resolver.close();
    main.removeCallbacksAndMessages(null);
    unregisterReceiver(noisy);
    if (player != null) player.release();
    audio.abandonAudioFocusRequest(focus);
    session.release();
    instance = null;
    super.onDestroy();
  }
}
