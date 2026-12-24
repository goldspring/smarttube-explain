package fork.sceneexplain;

/** 解説する区間(秒)。最初と最後が動画の範囲、最短、最長を守るように動かす。 */
class SceneRange {
    static final int MIN_SEC = 1;
    static final int MAX_SEC = 120;
    static final int DEFAULT_SEC = 20;

    private final int mDuration;
    private int mStart;
    private int mEnd;

    /** 基準位置を「最後」、その20秒前を「最初」にする。動画の長さは1秒以上。 */
    SceneRange(int durationSec, int baseSec) {
        mDuration = Math.max(MIN_SEC, durationSec);
        mEnd = clamp(baseSec, Math.min(MIN_SEC, mDuration), mDuration);
        mStart = Math.max(0, mEnd - DEFAULT_SEC);
    }

    int getStart() {
        return mStart;
    }

    int getEnd() {
        return mEnd;
    }

    int getLength() {
        return mEnd - mStart;
    }

    int getDuration() {
        return mDuration;
    }

    /** 最長を超えるときは「最後」も一緒に動く。 */
    void moveStart(int deltaSec) {
        mStart = clamp(mStart + deltaSec, 0, mEnd - MIN_SEC);
        mEnd = Math.min(mEnd, mStart + MAX_SEC);
    }

    /** 最長を超えるときは「最初」も一緒に動く。 */
    void moveEnd(int deltaSec) {
        mEnd = clamp(mEnd + deltaSec, mStart + MIN_SEC, mDuration);
        mStart = Math.max(mStart, mEnd - MAX_SEC);
    }

    static String format(int sec) {
        int h = sec / 3600;
        int m = sec / 60 % 60;
        int s = sec % 60;
        return h > 0 ? h + ":" + pad(m) + ":" + pad(s) : m + ":" + pad(s);
    }

    private static String pad(int value) {
        return value < 10 ? "0" + value : String.valueOf(value);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
