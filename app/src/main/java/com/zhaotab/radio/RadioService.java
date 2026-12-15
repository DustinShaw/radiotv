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
import android.media.audiofx.Visualizer;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;

/** 后台播放服务：ExoPlayer 解码 HLS/MP3/AAC，前台通知保证息屏不断，音频焦点自动让出。 */
public class RadioService extends Service {

    public interface Callback {
        void onPlaying(String name);
        void onStopped();
        void onError(String msg);
        void onLevel(float level);   // 0..1 音频电平，驱动 VU 表
    }

    private static volatile Callback callback;
    private ExoPlayer player;
    private AudioManager audioManager;
    private AudioFocusRequest focusRequest;
    private AudioManager.OnAudioFocusChangeListener focusListener;
    private boolean hasFocus;
    private PowerManager.WakeLock wakeLock;
    private Visualizer visualizer;
    private static String curName = "";

    public static void setCallback(Callback c) { callback = c; }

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
                if (player != null) player.pause();
            } else if (fc == AudioManager.AUDIOFOCUS_GAIN) {
                if (player != null) player.play();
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
    }

    private static final class PlaybackListener implements Player.Listener {
        @Override public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_READY && callback != null) callback.onPlaying(curName);
        }
        @Override public void onPlayerError(PlaybackException e) {
            if (callback != null) callback.onError("播放失败");
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || intent.getAction() == null) return START_NOT_STICKY;
        switch (intent.getAction()) {
            case "PLAY":
                start(intent.getStringExtra("name"), intent.getStringExtra("url"));
                break;
            case "STOP":
                stop();
                stopSelf();   // 退出时彻底结束服务，避免空转残留
                break;
        }
        return START_NOT_STICKY;
    }

    private void start(String name, String url) {
        if (url == null || url.isEmpty()) return;
        resetPlayer();   // 内部复位，不回调 onStopped（避免切台时误显示"已停止"）
        curName = name == null ? "电台" : name;
        requestFocus();
        acquireWakeLock();
        player.setMediaItem(MediaItem.fromUri(url));
        player.prepare();
        player.play();
        attachVisualizer();
        notifyForeground();
    }

    /** 采集真实音频波形驱动 VU 表；无 RECORD_AUDIO 权限或不支持时静默跳过，由 UI 走动画兜底 */
    private void attachVisualizer() {
        releaseVisualizer();
        try {
            int session = player.getAudioSessionId();
            if (session == 0) return;   // session 尚未就绪
            visualizer = new Visualizer(session);
            visualizer.setCaptureSize(Visualizer.getCaptureSizeRange()[0]);
            visualizer.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
                @Override public void onWaveFormDataCapture(Visualizer v, byte[] wave, int rate) {
                    long sum = 0;
                    for (byte b : wave) { int s = b - 128; sum += s * s; }
                    double rms = Math.sqrt((double) sum / wave.length) / 128.0;
                    // 放大并压缩到 0..1，让小音量也有可见摆动
                    float lvl = (float) (rms * 3.2);
                    if (lvl > 1f) lvl = 1f;
                    if (callback != null) callback.onLevel(lvl);
                }
                @Override public void onFftDataCapture(Visualizer v, byte[] fft, int rate) { }
            }, Visualizer.getMaxCaptureRate() / 2, true, false);
            visualizer.setEnabled(true);
        } catch (Exception e) {
            releaseVisualizer();   // 无权限/不支持：UI 侧用动画兜底
        }
    }

    private void releaseVisualizer() {
        if (visualizer != null) {
            try { visualizer.setEnabled(false); visualizer.release(); } catch (Exception ignored) { }
            visualizer = null;
        }
    }

    /** 仅复位播放器，不通知 UI 停止状态 */
    private void resetPlayer() {
        releaseVisualizer();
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

    private void stop() {
        resetPlayer();
        if (callback != null) callback.onStopped();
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
        b.setContentTitle(curName).setContentText("正在播放")
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setOngoing(true);
        startForeground(1001, b.build());
    }

    public static void play(Context ctx, String name, String url) {
        Intent i = new Intent(ctx, RadioService.class);
        i.setAction("PLAY");
        i.putExtra("name", name);
        i.putExtra("url", url);
        ctx.startService(i);
    }

    public static void stop(Context ctx) {
        Intent i = new Intent(ctx, RadioService.class);
        i.setAction("STOP");
        ctx.startService(i);
    }

    @Override public void onDestroy() {
        releaseVisualizer();
        if (player != null) player.release();
        abandonFocus();
        releaseWakeLock();
        super.onDestroy();
    }
}
