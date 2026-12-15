package com.zhaotab.radio;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

/** 后台播放服务：ExoPlayer 解码 HLS/MP3/AAC，前台通知保证息屏不断。
 *  v2.0.0：增加显式状态机、用户主动暂停保护、上一台/下一台由 UI 编排、睡眠定时。 */
public class RadioService extends Service {

    public interface Callback {
        void onState(PlayState state, String name, String detail);
        void onSleepTick(int minutesLeft);
    }

    private static volatile Callback callback;
    private ExoPlayer player;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private AudioManager.OnAudioFocusChangeListener focusListener;
    private boolean hasFocus;
    private PowerManager.WakeLock wakeLock;

    private static String curName = "";
    private static PlayState curState = PlayState.IDLE;
    private static String curDetail = "";
    private static boolean userPaused = false;   // 用户主动暂停：音频焦点恢复时绝不自动出声
    private boolean focusLossPaused = false;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private int sleepMinutes = 0;
    private final Runnable sleepTick = new Runnable() {
        @Override public void run() {
            if (sleepMinutes <= 0) return;
            sleepMinutes--;
            FavoritesStore.setSleepMinutes(RadioService.this, sleepMinutes);
            if (callback != null) callback.onSleepTick(sleepMinutes);
            if (sleepMinutes == 0) {
                stop("睡眠定时已结束");
            } else {
                handler.postDelayed(this, 60_000L);
            }
        }
    };

    public static void setCallback(Callback c) { callback = c; }

    /** 新界面接入时主动拉一次当前状态，避免状态显示停留在旧值 */
    public static void query(Context ctx) {
        Intent i = new Intent(ctx, RadioService.class).setAction("QUERY");
        ctx.startService(i);
    }

    @Override public IBinder onBind(Intent intent) { return null; }

    @Override public void onCreate() {
        super.onCreate();
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "RadioTV::Playback");
            wakeLock.setReferenceCounted(false);
        }
        player = new ExoPlayer.Builder(this).build();
        player.addListener(new PlaybackListener());

        // 统一焦点变化逻辑，API 26 前后共用
        focusListener = fc -> {
            if (fc == AudioManager.AUDIOFOCUS_LOSS
                    || fc == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
                focusLossPaused = true;
                if (player != null && curState != PlayState.IDLE) {
                    player.pause();
                    emit(PlayState.PAUSED, "音频被其他应用占用");
                }
            } else if (fc == AudioManager.AUDIOFOCUS_GAIN) {
                hasFocus = true;
                // 关键：用户主动暂停时，焦点回来也不自动播放
                if (focusLossPaused && !userPaused && player != null
                        && curState != PlayState.IDLE && curState != PlayState.FAILED) {
                    focusLossPaused = false;
                    player.play();
                    emit(PlayState.BUFFERING, "正在恢复播放");
                }
            }
        };
        // AudioFocusRequest 是 API 26+，Android 6.0(API 23) 无此类，必须按版本构造
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setOnAudioFocusChangeListener(focusListener)
                    .build();
        }
        sleepMinutes = FavoritesStore.getSleepMinutes(this);
        if (sleepMinutes > 0) {
            handler.removeCallbacks(sleepTick);
            handler.postDelayed(sleepTick, 60_000L);
        }
    }

    private final class PlaybackListener implements Player.Listener {
        @Override public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_BUFFERING) {
                emit(PlayState.BUFFERING, "声音即将开始");
            } else if (state == Player.STATE_READY && player != null && player.isPlaying()) {
                emit(PlayState.PLAYING, "");
            }
        }
        @Override public void onPlayerError(PlaybackException e) {
            emit(PlayState.FAILED, "音源不可用，可换源或换台");
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) return START_NOT_STICKY;
        switch (intent.getAction()) {
            case "PLAY":
                userPaused = false;
                focusLossPaused = false;
                start(intent.getStringExtra("name"), intent.getStringExtra("url"));
                break;
            case "STOP":
                stop("已停止播放");
                stopSelf();
                break;
            case "PAUSE":
                pauseByUser();
                break;
            case "RESUME":
                resumeByUser();
                break;
            case "SLEEP":
                setSleep(intent.getIntExtra("minutes", 0));
                break;
            case "QUERY":
                emit(curState, curDetail);
                if (callback != null) callback.onSleepTick(sleepMinutes);
                break;
        }
        return START_NOT_STICKY;
    }

    private void start(String name, String url) {
        if (url == null || url.isEmpty()) return;
        resetPlayer();   // 内部复位，不广播 IDLE（避免切台瞬间闪"已停止"）
        curName = name == null ? "电台" : name;
        requestFocus();
        acquireWakeLock();
        player.setMediaItem(MediaItem.fromUri(url));
        emit(PlayState.CONNECTING, "正在建立连接");
        player.prepare();
        player.play();
        notifyForeground();
    }

    /** 仅复位播放器，不通知 UI 停止状态 */
    private void resetPlayer() {
        if (player != null) { player.stop(); player.clearMediaItems(); }
        abandonFocus();
        releaseWakeLock();
        stopForeground(true);
    }

    private void acquireWakeLock() {
        if (wakeLock != null && !wakeLock.isHeld()) {
            try { wakeLock.acquire(); } catch (Exception ignored) { }
        }
    }

    private void releaseWakeLock() {
        if (wakeLock != null && wakeLock.isHeld()) {
            try { wakeLock.release(); } catch (Exception ignored) { }
        }
    }

    private void pauseByUser() {
        if (curState == PlayState.IDLE || curState == PlayState.FAILED) return;
        userPaused = true;
        if (player != null) player.pause();
        emit(PlayState.PAUSED, "已手动暂停");
        notifyForeground();
    }

    private void resumeByUser() {
        if (curState == PlayState.IDLE || curState == PlayState.FAILED) return;
        userPaused = false;
        focusLossPaused = false;
        requestFocus();
        if (player != null) player.play();
        emit(PlayState.BUFFERING, "正在恢复播放");
        notifyForeground();
    }

    private void setSleep(int minutes) {
        handler.removeCallbacks(sleepTick);
        sleepMinutes = minutes < 0 ? 0 : minutes;
        FavoritesStore.setSleepMinutes(this, sleepMinutes);
        if (callback != null) callback.onSleepTick(sleepMinutes);
        if (sleepMinutes > 0) handler.postDelayed(sleepTick, 60_000L);
    }

    private void stop(String detail) {
        resetPlayer();
        userPaused = false;
        focusLossPaused = false;
        curName = "";
        emit(PlayState.IDLE, detail);
    }

    private void emit(PlayState state, String detail) {
        curState = state;
        curDetail = detail == null ? "" : detail;
        if (callback != null) callback.onState(curState, curName, curDetail);
        if (state == PlayState.PLAYING || state == PlayState.PAUSED) notifyForeground();
    }

    private void requestFocus() {
        if (audioManager == null || focusListener == null) return;
        int r;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequest != null) {
            r = audioManager.requestAudioFocus(focusRequest);
        } else {
            // 旧版 API（API 23 及以下）：用已废弃但仍有效的三参数方法
            r = audioManager.requestAudioFocus(focusListener,
                    AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN);
        }
        hasFocus = r == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
    }

    private void abandonFocus() {
        if (audioManager != null && hasFocus && focusListener != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focusRequest != null) {
                audioManager.abandonAudioFocusRequest(focusRequest);
            } else {
                audioManager.abandonAudioFocus(focusListener);
            }
            hasFocus = false;
        }
    }

    private void notifyForeground() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            NotificationChannel ch = new NotificationChannel("radio_tv", "电台播放",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            if (nm != null) nm.createNotificationChannel(ch);
            b = new Notification.Builder(this, "radio_tv");
        } else {
            b = new Notification.Builder(this);
        }
        String text = curState == PlayState.PAUSED ? "已暂停"
                : curState == PlayState.FAILED ? "播放失败" : curState.label;
        b.setContentTitle(curName).setContentText(text)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setOngoing(true);
        startForeground(1001, b.build());
    }

    public static void play(Context ctx, String name, String url) {
        Intent i = new Intent(ctx, RadioService.class).setAction("PLAY");
        i.putExtra("name", name);
        i.putExtra("url", url);
        ctx.startService(i);
    }

    public static void stop(Context ctx) {
        ctx.startService(new Intent(ctx, RadioService.class).setAction("STOP"));
    }

    public static void pause(Context ctx) {
        ctx.startService(new Intent(ctx, RadioService.class).setAction("PAUSE"));
    }

    public static void resume(Context ctx) {
        ctx.startService(new Intent(ctx, RadioService.class).setAction("RESUME"));
    }

    /** minutes=0 取消定时 */
    public static void sleep(Context ctx, int minutes) {
        Intent i = new Intent(ctx, RadioService.class).setAction("SLEEP");
        i.putExtra("minutes", minutes);
        ctx.startService(i);
    }

    @Override public void onDestroy() {
        handler.removeCallbacks(sleepTick);
        if (player != null) player.release();
        abandonFocus();
        releaseWakeLock();
        super.onDestroy();
    }
}
