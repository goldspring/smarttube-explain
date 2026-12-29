package fork.sceneexplain;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import com.liskovsoft.smartyoutubetv2.common.R;

/** 動画の上に重ねて、解説する区間の最初と最後を選ぶパネル。 */
class SceneRangeDialog extends OverlayDialog {
    /** パネルから動かす再生機能。 */
    interface Player {
        void seekTo(int sec);
        void setPlaying(boolean playing);
        long getPositionMs();
        long getDurationMs();
    }

    private static final long SEEK_DELAY_MS = 200;
    private static final long POLL_MS = 100;
    /** 動画の最後まで再生すると次の動画へ移ってしまうので、その手前で区間の最初に戻す。 */
    private static final long VIDEO_END_MARGIN_MS = 500;
    private final Handler mHandler = new Handler(Looper.getMainLooper());
    private final SceneRange mRange;
    private final Player mPlayer;
    private final Runnable mOnConfirm;
    private TextView mStartView;
    private TextView mEndView;
    private TextView mPreviewView;
    private TextView mLengthView;
    private SceneRangeBar mBar;
    private boolean mIsPreviewing;
    private int mPendingSeekSec;
    private final Runnable mSeek = this::seekNow;
    private final Runnable mPoll = this::pollPreview;

    SceneRangeDialog(Activity activity, SceneRange range, Player player, Runnable onConfirm) {
        // 下に置くと動画の字幕が隠れるので、上に出す
        super(activity, R.layout.scene_range_panel, Gravity.TOP,
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
        mRange = range;
        mPlayer = player;
        mOnConfirm = onConfirm;

        mStartView = findViewById(R.id.scene_range_start);
        mEndView = findViewById(R.id.scene_range_end);
        mPreviewView = findViewById(R.id.scene_range_preview);
        mLengthView = findViewById(R.id.scene_range_length);
        mBar = findViewById(R.id.scene_range_bar);
        View confirmView = findViewById(R.id.scene_range_confirm);

        setupEdge(mStartView, true);
        setupEdge(mEndView, false);
        // 決定ボタンで 最初 → 最後 → 解説する と順に進む
        mStartView.setOnClickListener(v -> mEndView.requestFocus());
        mEndView.setOnClickListener(v -> confirmView.requestFocus());
        mPreviewView.setOnClickListener(v -> togglePreview());
        confirmView.setOnClickListener(v -> {
            stopPreview();
            mOnConfirm.run();
        });
        confirmView.requestFocus();
        render();
    }

    private void setupEdge(TextView view, boolean isStart) {
        view.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                stopPreview();
                seekLater(isStart ? mRange.getStart() : mRange.getEnd());
            }
            render();
        });
        view.setOnKeyListener((v, keyCode, event) -> {
            if (keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) {
                return false;
            }
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                int step = stepFor(event.getRepeatCount());
                move(isStart, keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? -step : step);
            }
            return true; // 左右キーで隣へフォーカスを移さない
        });
        // タッチとマウス: 左半分で戻す、右半分で進める
        view.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_UP) {
                v.requestFocus();
                move(isStart, event.getX() < v.getWidth() / 2f ? -1 : 1);
            }
            return true;
        });
    }

    /** 押し続けるほど速く動かす。 */
    private static int stepFor(int repeatCount) {
        return repeatCount < 10 ? 1 : repeatCount < 30 ? 2 : 5;
    }

    private void move(boolean isStart, int deltaSec) {
        stopPreview();
        if (isStart) {
            mRange.moveStart(deltaSec);
        } else {
            mRange.moveEnd(deltaSec);
        }
        seekLater(isStart ? mRange.getStart() : mRange.getEnd());
        render();
    }

    /** キーを押し続けている間に何度もシークしないよう、少し待ってから映像を動かす。 */
    private void seekLater(int sec) {
        mPendingSeekSec = sec;
        mHandler.removeCallbacks(mSeek);
        mHandler.postDelayed(mSeek, SEEK_DELAY_MS);
    }

    private void seekNow() {
        mPlayer.seekTo(mPendingSeekSec);
    }

    private void togglePreview() {
        if (mIsPreviewing) {
            stopPreview();
            return;
        }
        mHandler.removeCallbacks(mSeek);
        mIsPreviewing = true;
        mPlayer.seekTo(mRange.getStart());
        mPlayer.setPlaying(true);
        mHandler.postDelayed(mPoll, POLL_MS);
        render();
    }

    /** 止めるまで、区間の最後に来るたびに最初へ戻す。 */
    private void pollPreview() {
        long endMs = Math.min(mRange.getEnd() * 1_000L, mPlayer.getDurationMs() - VIDEO_END_MARGIN_MS);
        if (mPlayer.getPositionMs() >= endMs) {
            mPlayer.seekTo(mRange.getStart());
        }
        mHandler.postDelayed(mPoll, POLL_MS);
    }

    private void stopPreview() {
        mHandler.removeCallbacks(mPoll);
        if (mIsPreviewing) {
            mIsPreviewing = false;
            mPlayer.setPlaying(false);
            render();
        }
    }

    private void render() {
        String start = SceneRange.format(mRange.getStart());
        String end = SceneRange.format(mRange.getEnd());
        mStartView.setText(getContext().getString(R.string.scene_range_start, start));
        mEndView.setText(getContext().getString(R.string.scene_range_end, end));
        mLengthView.setText(getContext().getString(R.string.scene_range_length, mRange.getLength()));
        mPreviewView.setText(mIsPreviewing ? R.string.scene_range_preview_stop : R.string.scene_range_preview);
        mBar.update(mRange, mStartView.isFocused(), mEndView.isFocused());
    }

    @Override
    public void dismiss() {
        mHandler.removeCallbacksAndMessages(null);
        super.dismiss();
    }
}
