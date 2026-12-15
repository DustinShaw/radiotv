package com.zhaotab.radio;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

/**
 * 熄屏听：全屏纯黑 + 屏幕亮度降到最低（视觉熄屏），播放由 RadioService 在前台继续；
 * 按返回键（或任意键/触摸）点亮并退出，回到主界面，音频不中断。
 */
public class ScreenOffActivity extends Activity {

    private static final long HINT_DELAY_MS = 3500;

    private final Handler handler = new Handler();
    private TextView hint;
    private float oldBrightness = -1f;
    private boolean leaving = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_screen_off);
        hint = findViewById(R.id.tvScreenOffHint);

        // 记录并压低亮度（0.0f 是系统允许的最低，不等于关闭背光，但视觉上接近熄屏）
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        oldBrightness = lp.screenBrightness;
        lp.screenBrightness = 0.0f;
        lp.flags |= WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON; // 熄屏时 CPU 不休眠，保证音频连续
        getWindow().setAttributes(lp);

        hideSystemUi();

        // 淡提示显示几秒后隐藏，避免长时间残留亮字
        handler.postDelayed(() -> {
            if (hint != null) hint.setVisibility(View.GONE);
        }, HINT_DELAY_MS);
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override protected void onResume() {
        super.onResume();
        hideSystemUi();
    }

    /** 点亮并退出：恢复亮度后 finish，音频由服务继续 */
    private void lightUp() {
        if (leaving) return;
        leaving = true;
        handler.removeCallbacksAndMessages(null);
        try {
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.screenBrightness = oldBrightness; // 还原为进入前的亮度（-1 表示跟随系统）
            getWindow().setAttributes(lp);
        } catch (Exception ignored) { }
        finish();
        overridePendingTransition(0, 0);
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        // 返回键点亮；其余按键同样点亮，符合"任意键唤醒"直觉
        lightUp();
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN) lightUp();
        return true;
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (!leaving && oldBrightness >= 0f) {
            try {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.screenBrightness = oldBrightness;
                getWindow().setAttributes(lp);
            } catch (Exception ignored) { }
        }
        super.onDestroy();
    }
}
