package fork.sceneexplain;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import com.liskovsoft.smartyoutubetv2.common.R;

import org.json.JSONException;

import java.util.Arrays;

/** 画面の右側に、Geminiの解説を届いた分から表示するパネル。閉じると問い合わせも止める。 */
class SceneExplainDialog extends OverlayDialog {
    interface Actions {
        void onReselect();
        void onChangeKey();
    }

    private static final String PREF_MODEL = "model";
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final String mKey;
    private final String mVideoId;
    private final String mVideoTitle;
    private final SceneRange mRange;
    private final TextView mStatusView;
    private final TextView mTextView;
    private final View mScrollView;
    private final TextView mModelView;
    private final SharedPreferences mPrefs;
    private GeminiModel mModel;
    private AlertDialog mModelDialog;
    private GeminiRequest mRequest;
    private ScreenListener mCurrentListener;

    SceneExplainDialog(Activity activity, String key, String videoId, String videoTitle, SceneRange range, Actions actions) {
        super(activity, R.layout.scene_explain_panel, Gravity.END,
                activity.getResources().getDisplayMetrics().widthPixels / 2, WindowManager.LayoutParams.MATCH_PARENT);
        mKey = key;
        mVideoId = videoId;
        mVideoTitle = videoTitle;
        mRange = range;
        mStatusView = findViewById(R.id.scene_explain_status);
        mTextView = findViewById(R.id.scene_explain_text);
        mScrollView = findViewById(R.id.scene_explain_scroll);
        mModelView = findViewById(R.id.scene_explain_model);
        mPrefs = activity.getSharedPreferences("scene_explain", Context.MODE_PRIVATE);
        mModel = GeminiModel.find(mPrefs.getString(PREF_MODEL, null));

        TextView titleView = findViewById(R.id.scene_explain_title);
        titleView.setText(activity.getString(R.string.scene_explain_title,
                SceneRange.format(range.getStart()), SceneRange.format(range.getEnd())));
        findViewById(R.id.scene_explain_reselect).setOnClickListener(v -> actions.onReselect());
        findViewById(R.id.scene_explain_change_key).setOnClickListener(v -> actions.onChangeKey());
        findViewById(R.id.scene_explain_again).setOnClickListener(v -> load());
        mModelView.setOnClickListener(v -> chooseModel(activity));
        load();
    }

    /** 選んだモデルは次回からも使う。別のモデルにしたら、同じ区間をすぐ解説し直す。 */
    private void chooseModel(Activity activity) {
        String[] labels = new String[GeminiModel.CHOICES.length];
        for (int i = 0; i < labels.length; i++) {
            labels[i] = GeminiModel.CHOICES[i].label;
        }
        mModelDialog = new AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.scene_explain_choose_model)
                .setSingleChoiceItems(labels, Arrays.asList(GeminiModel.CHOICES).indexOf(mModel), (dialog, which) -> {
                    dialog.dismiss();
                    if (GeminiModel.CHOICES[which] != mModel) {
                        mModel = GeminiModel.CHOICES[which];
                        mPrefs.edit().putString(PREF_MODEL, mModel.id).apply();
                        load();
                    }
                })
                .show();
    }

    private void load() {
        stop();
        mTextView.setText("");
        mModelView.setText(getContext().getString(R.string.scene_explain_model, mModel.label));
        mStatusView.setText(R.string.scene_explain_loading);
        mScrollView.scrollTo(0, 0);
        mScrollView.requestFocus(); // 上下キーですぐ読み進められるようにする

        mCurrentListener = new ScreenListener();
        try {
            mRequest = new GeminiRequest(getContext().getString(R.string.scene_explain_api_url), mModel, mKey,
                    ScenePrompt.build(mModel, mVideoId, mVideoTitle, mRange.getStart(), mRange.getEnd()), mCurrentListener);
            mRequest.start();
        } catch (JSONException e) {
            mStatusView.setText(R.string.scene_explain_error_other);
        }
    }

    private void stop() {
        if (mRequest != null) {
            mRequest.cancel();
            mRequest = null;
        }
        mCurrentListener = null;
    }

    @Override
    public void dismiss() {
        stop();
        if (mModelDialog != null) {
            mModelDialog.dismiss();
        }
        super.dismiss();
    }

    private static int toMessage(GeminiRequest.Problem problem) {
        switch (problem) {
            case KEY:
                return R.string.scene_explain_error_key;
            case QUOTA:
                return R.string.scene_explain_error_quota;
            case BUSY:
                return R.string.scene_explain_error_busy;
            case BLOCKED:
                return R.string.scene_explain_error_blocked;
            case NETWORK:
                return R.string.scene_explain_error_network;
            default:
                return R.string.scene_explain_error_other;
        }
    }

    /** 問い合わせ用のスレッドからの知らせを画面に反映する。やり直した後に古い問い合わせの分が届いても使わない。 */
    private class ScreenListener implements GeminiRequest.Listener {
        @Override
        public void onText(String text) {
            post(() -> {
                mTextView.setText(text.replace("**", ""));
                mStatusView.setText(R.string.scene_explain_writing);
            });
        }

        @Override
        public void onRetry() {
            post(() -> mStatusView.setText(R.string.scene_explain_retrying));
        }

        @Override
        public void onDone(boolean isComplete) {
            post(() -> mStatusView.setText(isComplete ? R.string.scene_explain_done : R.string.scene_explain_incomplete));
        }

        @Override
        public void onError(GeminiRequest.Problem problem, String detail) {
            post(() -> mStatusView.setText(getContext().getString(toMessage(problem)) + "\n" + detail));
        }

        private void post(Runnable update) {
            mHandler.post(() -> {
                if (mCurrentListener == this) {
                    update.run();
                }
            });
        }
    }
}
