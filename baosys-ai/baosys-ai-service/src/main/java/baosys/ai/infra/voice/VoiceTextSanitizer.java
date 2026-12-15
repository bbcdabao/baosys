package baosys.ai.infra.voice;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 面向语音播报（TTS）的文本清洗与智能分句工具。
 */
public final class VoiceTextSanitizer {

    private static final Pattern CODE_BLOCK_PATTERN = Pattern.compile("```[\\s\\S]*?```");
    private static final Pattern INLINE_MARKDOWN_PATTERN = Pattern.compile("[`*_#]+");
    private static final Pattern MULTI_SPACE_PATTERN = Pattern.compile("[ \\t]+");
    private static final Pattern MULTI_NEWLINE_PATTERN = Pattern.compile("\\n{2,}");

    private VoiceTextSanitizer() {}

    /**
     * 清理不适合语音朗读的 Markdown 标记与大段代码块，保证口语播报流畅自然。
     */
    public static String sanitizeForSpeech(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String cleaned = CODE_BLOCK_PATTERN.matcher(raw).replaceAll("，详细数据请查看屏幕展示。");
        cleaned = INLINE_MARKDOWN_PATTERN.matcher(cleaned).replaceAll("");
        cleaned = cleaned.replace("******", "已隐藏");
        cleaned = cleaned.replace("\r\n", "\n").replace('\r', '\n');
        cleaned = MULTI_SPACE_PATTERN.matcher(cleaned).replaceAll(" ");
        cleaned = MULTI_NEWLINE_PATTERN.matcher(cleaned).replaceAll("。");
        return cleaned.trim();
    }

    /**
     * 按中英文句末标点将文本切分为适合流式 TTS 合成的短句列表，每段不超过 {@code maxSegmentLen}。
     */
    public static List<String> splitSentences(String raw, int maxSegmentLen) {
        String text = sanitizeForSpeech(raw);
        if (text.isEmpty()) {
            return List.of();
        }
        int safeMax = Math.max(40, maxSegmentLen);
        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();

        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            current.append(ch);
            boolean boundary = ch == '。' || ch == '！' || ch == '？' || ch == '\n'
                || (ch == '!' || ch == '?' || ch == ';')
                || (ch == '.' && i + 1 < text.length() && Character.isWhitespace(text.charAt(i + 1)));

            if (boundary || current.length() >= safeMax) {
                String segment = current.toString().trim();
                if (!segment.isEmpty()) {
                    result.add(segment);
                }
                current.setLength(0);
            }
        }
        String tail = current.toString().trim();
        if (!tail.isEmpty()) {
            result.add(tail);
        }
        return result;
    }
}
