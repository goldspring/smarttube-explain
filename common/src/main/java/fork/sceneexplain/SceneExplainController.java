package fork.sceneexplain;

import android.app.Activity;
import android.app.Dialog;

import com.liskovsoft.sharedutils.helpers.MessageHelpers;
import com.liskovsoft.smartyoutubetv2.common.R;
import com.liskovsoft.smartyoutubetv2.common.app.models.data.Video;
import com.liskovsoft.smartyoutubetv2.common.app.models.playback.BasePlayerController;
import com.liskovsoft.smartyoutubetv2.common.app.views.PlaybackView;
import com.liskovsoft.smartyoutubetv2.common.utils.SimpleEditDialog;

/**
 * 「場面を解説」ボタンの処理。区間を選び、Geminiの解説を表示し、閉じたら元の再生に戻す。
 */
public class SceneExplainController extends BasePlayerController {
    /** 操作パネルを出してからこれ以上進んでいたら、ボタンを押した位置のほうを使う。 */
    private static final long BASE_VALID_MS = 30_000;
    private long mControlsShownPosMs = -1;
    private Dialog mDialog;

    @Override
    public void onControlsShown(boolean shown) {
        PlaybackView player = getPlayer();
        mControlsShownPosMs = shown && player != null ? player.getPositionMs() : -1;
    }

    @Override
    public void onSeekEnd() {
        mControlsShownPosMs = -1; // 操作パネルを出したまま移動したので、出した時点の位置は使えない
    }

    @Override
    public void onButtonClicked(int buttonId, int buttonState) {
        if (buttonId == R.id.action_scene_explain) {
            start();
        }
    }

    @Override
    public void onNewVideo(Video item) {
        mControlsShownPosMs = -1;
        closeDialog();
    }

    @Override
    public void onEngineReleased() {
        closeDialog();
    }

    @Override
    public void onViewDestroyed() {
        closeDialog();
    }

    private void start() {
        PlaybackView player = getPlayer();
        Video video = getVideo();
        Activity activity = getActivity();

        if (player == null || video == null || video.videoId == null || activity == null || activity.isFinishing()) {
            return;
        }

        int durationSec = (int) (player.getDurationMs() / 1_000);

        if (video.isLive || durationSec <= 0) {
            MessageHelpers.showMessage(getContext(), R.string.scene_range_unsupported);
            return;
        }

        closeDialog();

        Scene scene = new Scene(player, activity, video, player.getPositionMs(), player.getPlayWhenReady(),
                new SceneRange(durationSec, (int) (getBasePositionMs(player.getPositionMs()) / 1_000)));
        player.setPlayWhenReady(false);
        player.showOverlay(false);
        showRange(scene);
    }

    private void showRange(Scene scene) {
        show(scene, new SceneRangeDialog(scene.activity, scene.range, new RangePlayer(scene.player), () -> {
            closeDialog();
            if (new GeminiKeyStore(getContext()).load() == null) {
                askKey(scene, () -> restore(scene));
            } else {
                showExplanation(scene);
            }
        }));
    }

    private void showExplanation(Scene scene) {
        String key = new GeminiKeyStore(getContext()).load();
        show(scene, new SceneExplainDialog(scene.activity, key, scene.videoId, scene.title, scene.range,
                new SceneExplainDialog.Actions() {
                    @Override
                    public void onReselect() {
                        closeDialog();
                        showRange(scene);
                    }

                    @Override
                    public void onChangeKey() {
                        askKey(scene, () -> { }); // やめたら、表示中の解説をそのまま残す
                    }
                }));
    }

    /** 閉じるまでの間は動画を止めておき、戻るキーで閉じたら元の再生に戻す。 */
    private void show(Scene scene, Dialog dialog) {
        mDialog = dialog;
        dialog.setOnCancelListener(d -> {
            mDialog = null;
            restore(scene);
        });
        dialog.show();
    }

    private void askKey(Scene scene, Runnable onCancel) {
        boolean[] isSaved = {false};
        SimpleEditDialog.showPassword(scene.activity, getContext().getString(R.string.scene_explain_key_title), null, value -> {
            String key = value.trim();
            if (!key.matches("[\\x21-\\x7e]+") || !new GeminiKeyStore(getContext()).save(key)) {
                MessageHelpers.showMessage(getContext(), R.string.scene_explain_key_invalid);
                return false;
            }
            isSaved[0] = true;
            return true;
        }, () -> {
            if (!isCurrent(scene)) {
                return;
            }
            if (isSaved[0]) {
                closeDialog();
                showExplanation(scene);
            } else {
                onCancel.run();
            }
        });
    }

    private long getBasePositionMs(long currentPosMs) {
        long elapsedMs = currentPosMs - mControlsShownPosMs;
        return mControlsShownPosMs >= 0 && elapsedMs >= 0 && elapsedMs <= BASE_VALID_MS ? mControlsShownPosMs : currentPosMs;
    }

    /** ボタンを押す前の位置と再生状態に戻す。その間に別の動画へ移っていたら何もしない。 */
    private void restore(Scene scene) {
        if (isCurrent(scene)) {
            scene.player.setPositionMs(scene.returnPosMs);
            scene.player.setPlayWhenReady(scene.wasPlaying);
        }
    }

    private boolean isCurrent(Scene scene) {
        Video video = getVideo();
        return getPlayer() == scene.player && scene.player.isEngineInitialized() && !scene.activity.isFinishing()
                && video != null && scene.videoId.equals(video.videoId);
    }

    private void closeDialog() {
        if (mDialog != null) {
            mDialog.dismiss();
            mDialog = null;
        }
    }

    /** ボタンを押した時点の動画と再生状態。 */
    private static class Scene {
        final PlaybackView player;
        final Activity activity;
        final String videoId;
        final String title;
        final long returnPosMs;
        final boolean wasPlaying;
        final SceneRange range;

        Scene(PlaybackView player, Activity activity, Video video, long returnPosMs, boolean wasPlaying, SceneRange range) {
            this.player = player;
            this.activity = activity;
            this.videoId = video.videoId;
            this.title = video.getTitleFull();
            this.returnPosMs = returnPosMs;
            this.wasPlaying = wasPlaying;
            this.range = range;
        }
    }

    private static class RangePlayer implements SceneRangeDialog.Player {
        private final PlaybackView mPlayer;

        RangePlayer(PlaybackView player) {
            mPlayer = player;
        }

        @Override
        public void seekTo(int sec) {
            mPlayer.setPositionMs(sec * 1_000L);
        }

        @Override
        public void setPlaying(boolean playing) {
            mPlayer.setPlayWhenReady(playing);
        }

        @Override
        public long getPositionMs() {
            return mPlayer.getPositionMs();
        }
    }
}
