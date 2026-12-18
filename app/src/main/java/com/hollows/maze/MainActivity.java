package com.hollows.maze;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.FrameLayout;

public final class MainActivity extends Activity implements Game.Haptics, HudView.Listener {
    private Sound sound;
    private Game game;
    private Game.Input input;
    private GameSurface surface;
    private HudView hud;
    private SharedPreferences prefs;
    private Vibrator vibrator;
    private int savedBest;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (Build.VERSION.SDK_INT >= 28) {
            getWindow().getAttributes().layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        prefs = getSharedPreferences("hollows", Context.MODE_PRIVATE);
        vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);

        sound = new Sound();
        game = new Game(sound, this);
        // (saves from before the story could be deeper than its last chapter)
        game.best = savedBest = Math.max(1, Math.min(Story.CHAPTERS, prefs.getInt("best", 1)));
        game.endingsFound = prefs.getInt("endings", 0) & 3;
        game.lastEnding = Math.max(0, Math.min(2, prefs.getInt("lastEnding", 0)));
        game.catches = Math.max(0, prefs.getInt("catches", 0));
        game.storyTime = Math.max(0f, prefs.getFloat("storyTime", 0f));
        game.quality = Math.max(0, Math.min(2, prefs.getInt("quality", 1)));
        game.brightness = Math.max(0.6f, Math.min(1.6f, prefs.getFloat("brightness", 1f)));
        input = new Game.Input();

        surface = new GameSurface(this, game, input);
        hud = new HudView(this, game, input, surface, this);
        FrameLayout root = new FrameLayout(this);
        root.addView(surface, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        root.addView(hud, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);
        hideSystemUi();
    }

    @Override
    public void buzz(long ms, int amplitude) {
        Vibrator v = vibrator;
        if (v == null || !v.hasVibrator()) return;
        try {
            v.vibrate(VibrationEffect.createOneShot(ms, Math.max(1, Math.min(255, amplitude))));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void settingsChanged() {
        save();
    }

    private void save() {
        savedBest = Math.max(savedBest, game.best);
        prefs.edit()
                .putInt("best", savedBest)
                .putInt("quality", game.quality)
                .putFloat("brightness", game.brightness)
                .putInt("endings", game.endingsFound)
                .putInt("lastEnding", game.lastEnding)
                .putInt("catches", game.catches)
                .putFloat("storyTime", game.storyTime)
                .apply();
    }

    @SuppressWarnings("deprecation")
    private void hideSystemUi() {
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        surface.onResume();
        sound.start();
    }

    @Override
    protected void onPause() {
        // anything in progress waits behind the pause screen
        input.command(Game.CMD_PAUSE);
        surface.onPause();
        sound.stop();
        save();
        super.onPause();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        switch (game.state) {
            case Game.PLAY:
                input.command(Game.CMD_PAUSE);
                break;
            case Game.PAUSED:
                input.command(Game.CMD_RESUME);
                break;
            case Game.DEAD:
            case Game.ESCAPED:
            case Game.CARD:
            case Game.ENDING:
                input.command(Game.CMD_QUIT);
                break;
            case Game.CAUGHT:
            case Game.FINALE:
                break;
            default:
                super.onBackPressed();
        }
    }
}
