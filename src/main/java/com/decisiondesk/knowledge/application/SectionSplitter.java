package com.decisiondesk.knowledge.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Splits a page into sections at heading lines, so each chunk can carry the title of the section it belongs to
 * ("4. Merit Scholarship") and a chunk never mixes two sections. The current heading carries over to the next page.
 * <p>
 * A heading is a short line (at most {@value #MAX_HEADING_LENGTH} chars, no sentence-ending period) that is either
 * <ul>
 * <li>numbered or labelled ("4.", "4.2", "IV.", "B.", "Section 3", "Article 2", "Chapter 1") and in Title Case, or</li>
 * <li>written in capitals ("ELIGIBILITY REQUIREMENTS").</li>
 * </ul>
 * Numbered list items that are sentences ("1. Students must be enrolled full time") are not Title Case, so they stay text.
 */
final class SectionSplitter {

    static final int MAX_HEADING_LENGTH = 90;
    private static final int MAX_HEADING_WORDS = 12;
    private static final Pattern NUMBERED = Pattern.compile(
            "^(?:(?:section|article|chapter|part|clause|appendix|schedule|annex)\\s+[\\w.-]+[.:)]?"
                    + "|\\d{1,2}(?:\\.\\d{1,2}){0,3}[.)]?"
                    + "|[IVXLC]{1,6}[.)]"
                    + "|[A-Z][.)])\\s+(.+)$",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern LETTER = Pattern.compile("\\p{L}");
    private static final Set<String> SMALL_WORDS = Set.of("a", "an", "and", "as", "at", "by", "for", "from", "in",
            "into", "of", "on", "or", "the", "to", "with", "per", "vs", "via", "&", "-");

    private SectionSplitter() {
    }

    /**
     * @param pageText cleaned page text (lines separated by \n)
     * @param carried  heading in force at the start of the page (from earlier pages), or null
     */
    static List<Section> split(String pageText, String carried) {
        List<Section> sections = new ArrayList<>();
        String heading = carried;
        StringBuilder body = new StringBuilder();
        for (String line : pageText.split("\n", -1)) {
            String trimmed = line.strip();
            if (isHeading(trimmed)) {
                if (!body.toString().isBlank()) {
                    sections.add(new Section(heading, body.toString()));
                }
                body.setLength(0);
                heading = trimmed;
            }
            body.append(line).append('\n');
        }
        if (!body.toString().isBlank()) {
            sections.add(new Section(heading, body.toString()));
        }
        return sections;
    }

    static boolean isHeading(String line) {
        if (line.isEmpty() || line.length() > MAX_HEADING_LENGTH || line.endsWith(".") || line.endsWith(",")
                || line.endsWith(";")) {
            return false;
        }
        String[] words = line.split("\\s+");
        if (words.length > MAX_HEADING_WORDS || countLetters(line) < 3) {
            return false;
        }
        var numbered = NUMBERED.matcher(line);
        if (numbered.matches()) {
            return isTitleCase(numbered.group(1)) || isUpperCase(numbered.group(1));
        }
        return words.length >= 1 && isUpperCase(line) && countLetters(line) >= 4;
    }

    private static boolean isUpperCase(String text) {
        boolean anyLetter = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetter(c)) {
                anyLetter = true;
                if (Character.isLowerCase(c)) {
                    return false;
                }
            }
        }
        return anyLetter;
    }

    /** Most significant words start with a capital: "Eligibility Requirements", "Terms of Award". */
    private static boolean isTitleCase(String text) {
        int significant = 0;
        int capitalised = 0;
        for (String word : text.split("\\s+")) {
            String bare = word.replaceAll("^[^\\p{L}\\d]+|[^\\p{L}\\d]+$", "");
            if (bare.isEmpty() || SMALL_WORDS.contains(bare.toLowerCase())) {
                continue;
            }
            significant++;
            if (Character.isUpperCase(bare.charAt(0)) || Character.isDigit(bare.charAt(0))) {
                capitalised++;
            }
        }
        return significant > 0 && capitalised * 10 >= significant * 8;
    }

    private static int countLetters(String text) {
        return (int) LETTER.matcher(text).results().count();
    }

    /** Text under one heading on one page; heading is null before the first heading of the document. */
    record Section(String heading, String text) {
    }
}
