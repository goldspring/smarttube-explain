package fork.sceneexplain;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Window;
import android.view.WindowManager;

/** 動画の上に重ねるパネル。動画を暗くせず、開いている間は画面を消さない。 */
abstract class OverlayDialog extends Dialog {
    OverlayDialog(Activity activity, int layoutId, int gravity, int width, int height) {
        super(activity);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setContentView(layoutId);
        setCanceledOnTouchOutside(false);

        Window window = getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            window.setGravity(gravity);
            window.setLayout(width, height);
        }
    }
}
