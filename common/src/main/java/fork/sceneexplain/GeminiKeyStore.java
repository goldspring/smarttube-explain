package fork.sceneexplain;

import android.content.Context;

import androidx.core.content.ContextCompat;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;

/** APIキーの保存場所。アプリ専用で、端末のバックアップにもアプリのバックアップ機能にも含まれない。 */
class GeminiKeyStore {
    private final File mFile;

    GeminiKeyStore(Context context) {
        mFile = new File(ContextCompat.getNoBackupFilesDir(context), "scene_explain_key");
    }

    /** @return 未登録なら null */
    String load() {
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(new FileInputStream(mFile), "UTF-8"))) {
            return reader.readLine();
        } catch (IOException e) {
            return null;
        }
    }

    boolean save(String key) {
        try (FileOutputStream out = new FileOutputStream(mFile)) {
            out.write(key.getBytes("UTF-8"));
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
