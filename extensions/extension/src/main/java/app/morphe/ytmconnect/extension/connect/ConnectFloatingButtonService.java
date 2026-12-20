package app.morphe.ytmconnect.extension.connect;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.IBinder;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.Toast;

import android.media.session.MediaController;

/**
 * Floating button overlay service. Shows a small "Connect" button on top of YouTube Music
 * that opens {@link ConnectActivity} as a dialog overlay.
 */
public class ConnectFloatingButtonService extends Service {

    private WindowManager windowManager;
    private View floatingButton;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    public static void start(Context context) {
        Intent intent = new Intent(context, ConnectFloatingButtonService.class);
        context.startService(intent);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        showFloatingButton();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        hideFloatingButton();
    }

    private void showFloatingButton() {
        if (floatingButton != null) return;

        windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (windowManager == null) {
            android.util.Log.e("ConnectFloatingButtonService", "WindowManager is null");
            return;
        }

        Button btn = new Button(this);
        btn.setText("Connect");
        btn.setTextColor(0xFFFFFFFF);
        btn.setBackgroundResource(android.R.drawable.btn_default);
        floatingButton = btn;

        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                getOverlayType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);

        params.gravity = Gravity.TOP | Gravity.RIGHT;
        params.x = 20;
        params.y = 200;

        floatingButton.setOnClickListener(v -> {
            Intent intent2 = new Intent(getApplicationContext(), ConnectActivity.class);
            intent2.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent2);
        });

        try {
            windowManager.addView(floatingButton, params);
            android.util.Log.d("ConnectFloatingButtonService", "Floating button added successfully");
        } catch (Exception e) {
            android.util.Log.e("ConnectFloatingButtonService", "Failed to add floating button view", e);
            floatingButton = null;
            windowManager = null;
        }
    }

    private int getOverlayType() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            return WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;
        } else {
            return WindowManager.LayoutParams.TYPE_PHONE;
        }
    }

    private void hideFloatingButton() {
        if (floatingButton != null && windowManager != null) {
            try {
                windowManager.removeView(floatingButton);
            } catch (Exception e) {
                android.util.Log.e("ConnectFloatingButtonService", "Failed to remove floating button", e);
            }
            floatingButton = null;
        }
    }
}
