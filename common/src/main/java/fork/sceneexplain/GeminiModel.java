package fork.sceneexplain;

/** 使うモデルと思考量。思考量はモデルごとに選べる値が違うので、組で扱う。 */
class GeminiModel {
    /** 画面で選べるモデル。fork-tools/compare_models.sh で実測し、2回とも最後まで答えたものから選んだ。 */
    static final GeminiModel[] CHOICES = {
            new GeminiModel("gemini-3.5-flash-lite", "MINIMAL", "3.5 Flash-Lite（速さ重視）"),
            new GeminiModel("gemini-helium", "MINIMAL", "Helium（バランス）"),
            new GeminiModel("gemini-4-hydrogen", "LOW", "4 Hydrogen（詳しさ重視）"),
    };
    static final GeminiModel DEFAULT = CHOICES[0];

    final String id;
    final String thinkingLevel;
    final String label;

    GeminiModel(String id, String thinkingLevel) {
        this(id, thinkingLevel, id);
    }

    private GeminiModel(String id, String thinkingLevel, String label) {
        this.id = id;
        this.thinkingLevel = thinkingLevel;
        this.label = label;
    }

    /** @return 選択肢にないidや null なら DEFAULT */
    static GeminiModel find(String id) {
        for (GeminiModel model : CHOICES) {
            if (model.id.equals(id)) {
                return model;
            }
        }
        return DEFAULT;
    }
}
