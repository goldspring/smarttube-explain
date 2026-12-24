package fork.sceneexplain;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/** 選んだ区間の周り(最大3分)だけを拡大して見せる帯。長い動画でも区間の動きが見えるようにする。 */
public class SceneRangeBar extends View {
    private static final int WINDOW_SEC = 180;
    private static final int MARGIN_SEC = 10;
    private final Paint mPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int mWindowStart = -1;
    private int mWindowLength = WINDOW_SEC;
    private int mStart;
    private int mEnd;
    private boolean mIsStartActive;
    private boolean mIsEndActive;

    public SceneRangeBar(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    void update(SceneRange range, boolean isStartActive, boolean isEndActive) {
        mStart = range.getStart();
        mEnd = range.getEnd();
        mIsStartActive = isStartActive;
        mIsEndActive = isEndActive;
        mWindowLength = Math.min(WINDOW_SEC, range.getDuration());
        int maxStart = range.getDuration() - mWindowLength;

        if (mWindowStart < 0) {
            mWindowStart = (mStart + mEnd - mWindowLength) / 2;
        }

        // 端に近づいたら、見えている範囲のほうをずらす
        mWindowStart = Math.min(mWindowStart, mStart - MARGIN_SEC);
        mWindowStart = Math.max(mWindowStart, mEnd + MARGIN_SEC - mWindowLength);
        mWindowStart = Math.max(0, Math.min(maxStart, mWindowStart));
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float density = getResources().getDisplayMetrics().density;
        float knob = 8 * density;
        float y = getHeight() / 2f;
        float startX = toX(mStart, knob);
        float endX = toX(mEnd, knob);

        mPaint.setStrokeCap(Paint.Cap.ROUND);
        mPaint.setStrokeWidth(4 * density);
        mPaint.setColor(0x66FFFFFF);
        canvas.drawLine(knob, y, getWidth() - knob, y, mPaint);
        mPaint.setColor(0xFFFF4444);
        canvas.drawLine(startX, y, endX, y, mPaint);
        mPaint.setColor(0xFFFFFFFF);
        canvas.drawCircle(startX, y, mIsStartActive ? knob : knob * 0.6f, mPaint);
        canvas.drawCircle(endX, y, mIsEndActive ? knob : knob * 0.6f, mPaint);
    }

    private float toX(int sec, float padding) {
        return padding + (getWidth() - 2 * padding) * (sec - mWindowStart) / mWindowLength;
    }
}
