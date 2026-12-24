package fork.sceneexplain;

import android.content.Context;

import androidx.core.content.ContextCompat;
import androidx.leanback.widget.Action;

import com.liskovsoft.smartyoutubetv2.tv.R;

/** プレーヤーに並ぶ「場面を解説」ボタン。 */
public class SceneExplainAction extends Action {
    public SceneExplainAction(Context context) {
        super(R.id.action_scene_explain);
        setIcon(ContextCompat.getDrawable(context, R.drawable.action_scene_explain));
        setLabel1(context.getString(R.string.action_scene_explain));
    }
}
