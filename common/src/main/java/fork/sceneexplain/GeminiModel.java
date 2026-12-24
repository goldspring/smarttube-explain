package fork.sceneexplain;

/** 使うモデルと思考量。思考量はモデルごとに選べる値が違うので、組で扱う。 */
class GeminiModel {
    static final GeminiModel DEFAULT = new GeminiModel("gemini-3.5-flash-lite", "MINIMAL");

    final String id;
    final String thinkingLevel;

    GeminiModel(String id, String thinkingLevel) {
        this.id = id;
        this.thinkingLevel = thinkingLevel;
    }
}
