package baosys.ai.infra.kb;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 标题感知的轻量文本切片器（供未启用 Python 执行面时的纯文本/Markdown 兜底索引使用）。
 */
public final class SimpleTextChunker {

    private static final Pattern HEADING_PATTERN = Pattern.compile("^(#{1,6})\\s+(.+)$");

    private SimpleTextChunker() {}

    /**
     * 按 Markdown 标题边界与滑动窗口切分文本。
     */
    public static List<ChunkDraft> split(String text, int chunkSize, int chunkOverlap) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        int safeSize = Math.max(100, Math.min(chunkSize, 4000));
        int safeOverlap = Math.max(0, Math.min(chunkOverlap, safeSize / 2));

        String normalized = text.replace("\r\n", "\n").replace("\r", "\n");
        String[] lines = normalized.split("\n");

        List<Section> sections = new ArrayList<>();
        String currentHeading = null;
        StringBuilder currentBody = new StringBuilder();
        for (String line : lines) {
            Matcher matcher = HEADING_PATTERN.matcher(line.trim());
            if (matcher.matches()) {
                if (!currentBody.toString().isBlank()) {
                    sections.add(new Section(currentHeading, currentBody.toString().trim()));
                    currentBody.setLength(0);
                }
                currentHeading = matcher.group(2).trim();
            } else {
                currentBody.append(line).append('\n');
            }
        }
        if (!currentBody.toString().isBlank()) {
            sections.add(new Section(currentHeading, currentBody.toString().trim()));
        }

        List<ChunkDraft> chunks = new ArrayList<>();
        int index = 0;
        for (Section section : sections) {
            String body = section.content();
            if (body.length() <= safeSize) {
                chunks.add(new ChunkDraft(index++, section.heading(), body, estimateTokens(body)));
                continue;
            }
            int pos = 0;
            while (pos < body.length()) {
                int end = Math.min(body.length(), pos + safeSize);
                if (end < body.length()) {
                    int breakPos = findNaturalBreak(body, pos, end);
                    if (breakPos > pos + safeSize / 2) {
                        end = breakPos;
                    }
                }
                String piece = body.substring(pos, end).trim();
                if (!piece.isEmpty()) {
                    chunks.add(new ChunkDraft(index++, section.heading(), piece, estimateTokens(piece)));
                }
                if (end >= body.length()) {
                    break;
                }
                pos = Math.max(pos + 1, end - safeOverlap);
            }
        }
        return chunks;
    }

    private static int findNaturalBreak(String text, int start, int end) {
        int para = text.lastIndexOf("\n\n", end);
        if (para > start) {
            return para;
        }
        for (int i = end - 1; i > start; i--) {
            char c = text.charAt(i);
            if (c == '。' || c == '！' || c == '？' || c == '\n' || c == '.') {
                return i + 1;
            }
        }
        return end;
    }

    private static int estimateTokens(String text) {
        return Math.max(1, (int) Math.ceil(text.length() / 2.0));
    }

    private record Section(String heading, String content) {}

    /**
     * 待入库分块草稿。
     */
    public record ChunkDraft(
        int chunkIndex,
        String sectionTitle,
        String content,
        int tokenEstimate
    ) {}
}
