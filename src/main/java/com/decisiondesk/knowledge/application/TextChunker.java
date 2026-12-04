package com.decisiondesk.knowledge.application;

import java.util.ArrayList;
import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.decisiondesk.config.DecisionDeskProperties;

/**
 * Splits one page's text into overlapping chunks (~500 tokens, ~80 overlap; docs/04-knowledge-rag.md).
 * Works page by page, so a chunk never spans two pages and its page number is exact for citations.
 * Splits on paragraph, then sentence boundaries; only an overlong sentence is cut at a word boundary.
 */
@Component
public class TextChunker {

    /** Rough English average; good enough for sizing chunks without a tokenizer. */
    static final int CHARS_PER_TOKEN = 4;

    private final int maxChars;
    private final int overlapChars;

    @Autowired
    public TextChunker(DecisionDeskProperties properties) {
        this(properties.rag().chunkSizeTokens() * CHARS_PER_TOKEN,
                properties.rag().chunkOverlapTokens() * CHARS_PER_TOKEN);
    }

    TextChunker(int maxChars, int overlapChars) {
        this.maxChars = maxChars;
        this.overlapChars = overlapChars;
    }

    public List<String> chunk(String pageText) {
        List<String> sentences = sentences(pageText);
        List<String> chunks = new ArrayList<>();
        List<String> current = new ArrayList<>();
        int currentLength = 0;
        int newSentences = 0; // sentences added since the last chunk (the rest is carried-over overlap)

        for (String sentence : sentences) {
            if (currentLength > 0 && currentLength + 1 + sentence.length() > maxChars) {
                if (newSentences > 0) {
                    chunks.add(String.join(" ", current));
                    current = overlapTail(current);
                } else {
                    current = new ArrayList<>(); // overlap alone would not fit with this sentence
                }
                currentLength = joinedLength(current);
                newSentences = 0;
            }
            current.add(sentence);
            currentLength += (currentLength > 0 ? 1 : 0) + sentence.length();
            newSentences++;
        }
        if (newSentences > 0) {
            chunks.add(String.join(" ", current));
        }
        return chunks;
    }

    public static int estimateTokens(String text) {
        return Math.max(1, (text.length() + CHARS_PER_TOKEN - 1) / CHARS_PER_TOKEN);
    }

    /** Trailing sentences of the previous chunk, up to the overlap size, to keep context across chunks. */
    private List<String> overlapTail(List<String> previous) {
        List<String> tail = new ArrayList<>();
        int length = 0;
        for (int i = previous.size() - 1; i >= 0; i--) {
            String sentence = previous.get(i);
            if (length + sentence.length() > overlapChars) {
                break;
            }
            tail.addFirst(sentence);
            length += sentence.length() + 1;
        }
        return tail;
    }

    private List<String> sentences(String text) {
        List<String> result = new ArrayList<>();
        for (String paragraph : text.split("\\n\\s*\\n")) {
            for (String sentence : paragraph.replaceAll("\\s+", " ").strip().split("(?<=[.!?;:])\\s+")) {
                if (sentence.isBlank()) {
                    continue;
                }
                if (sentence.length() <= maxChars) {
                    result.add(sentence);
                } else {
                    result.addAll(hardSplit(sentence));
                }
            }
        }
        return result;
    }

    private List<String> hardSplit(String sentence) {
        List<String> parts = new ArrayList<>();
        int start = 0;
        while (start < sentence.length()) {
            int end = Math.min(sentence.length(), start + maxChars);
            if (end < sentence.length()) {
                int space = sentence.lastIndexOf(' ', end);
                if (space > start) {
                    end = space;
                }
            }
            parts.add(sentence.substring(start, end).strip());
            start = end;
        }
        return parts;
    }

    private static int joinedLength(List<String> parts) {
        return parts.isEmpty() ? 0 : String.join(" ", parts).length();
    }
}
