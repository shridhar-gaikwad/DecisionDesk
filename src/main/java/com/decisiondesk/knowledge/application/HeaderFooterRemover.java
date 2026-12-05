package com.decisiondesk.knowledge.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Removes running headers and footers before chunking, so repeated lines ("Riverside College – Confidential",
 * "Page 3 of 12") do not pollute chunks and search.
 * <ul>
 * <li>A line within the first or last {@value #EDGE_LINES} lines of a page is a header/footer when the same line
 * (digits ignored, so page numbers match) sits at the edge of at least half of the pages (minimum 2).</li>
 * <li>A bare page-number line at a page edge ("7", "- 7 -", "Page 7 of 12", "7/12") is always removed.</li>
 * </ul>
 * Body text is never touched: only edge lines are candidates. Removed header/footer text is returned once per
 * document (it may hold the policy name, version or effective date) and stored as its own chunk.
 */
final class HeaderFooterRemover {

    static final int EDGE_LINES = 3;
    private static final double MIN_PAGE_SHARE = 0.5;
    private static final int MAX_LINE_LENGTH = 200;
    private static final Pattern PAGE_NUMBER = Pattern.compile(
            "(?i)^[-–—\\s]*(page|p\\.|pg\\.?)?\\s*\\d{1,4}\\s*((of|/)\\s*\\d{1,4})?[-–—\\s]*$");
    private static final Pattern DIGITS = Pattern.compile("\\d+");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    private HeaderFooterRemover() {
    }

    /**
     * @param pages raw text per page (lines separated by \n)
     * @return the pages without header/footer lines, plus each distinct removed header/footer line once
     *         (page numbers excluded) with the first page it appeared on, so its information is not lost
     */
    static Result remove(List<String> pages) {
        List<List<String>> lines = pages.stream().map(HeaderFooterRemover::lines).toList();
        Set<String> repeated = repeatedEdgeLines(lines);

        List<String> result = new ArrayList<>(pages.size());
        Map<String, KeptLine> kept = new LinkedHashMap<>();
        for (int page = 0; page < lines.size(); page++) {
            List<String> pageLines = lines.get(page);
            List<Integer> edges = edgeIndexes(pageLines);
            Set<Integer> drop = new HashSet<>();
            for (int index : edges) {
                String line = pageLines.get(index);
                if (isPageNumber(line)) {
                    drop.add(index);
                } else if (repeated.contains(key(line))) {
                    drop.add(index);
                    kept.putIfAbsent(key(line), new KeptLine(SPACES.matcher(line.strip()).replaceAll(" "), page + 1));
                }
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < pageLines.size(); i++) {
                if (!drop.contains(i)) {
                    sb.append(pageLines.get(i)).append('\n');
                }
            }
            result.add(sb.toString());
        }
        return new Result(result, new ArrayList<>(kept.values()));
    }

    /** One distinct header/footer line, as first seen (its page numbers are from that page). */
    record KeptLine(String text, int firstPage) {
    }

    record Result(List<String> pages, List<KeptLine> headerFooterLines) {
    }

    private static Set<String> repeatedEdgeLines(List<List<String>> pages) {
        int needed = Math.max(2, (int) Math.ceil(pages.size() * MIN_PAGE_SHARE));
        if (pages.size() < 2) {
            return Set.of();
        }
        Map<String, Integer> pageCounts = new HashMap<>();
        for (List<String> pageLines : pages) {
            Set<String> seenOnPage = new HashSet<>();
            for (int index : edgeIndexes(pageLines)) {
                String key = key(pageLines.get(index));
                if (!key.isEmpty() && seenOnPage.add(key)) {
                    pageCounts.merge(key, 1, Integer::sum);
                }
            }
        }
        Set<String> repeated = new HashSet<>();
        pageCounts.forEach((key, count) -> {
            if (count >= needed) {
                repeated.add(key);
            }
        });
        return repeated;
    }

    /** Indexes of the first and last non-blank lines of a page (up to EDGE_LINES each). */
    private static List<Integer> edgeIndexes(List<String> pageLines) {
        List<Integer> nonBlank = new ArrayList<>();
        for (int i = 0; i < pageLines.size(); i++) {
            if (!pageLines.get(i).isBlank()) {
                nonBlank.add(i);
            }
        }
        Set<Integer> edges = new LinkedHashSet<>();
        for (int i = 0; i < Math.min(EDGE_LINES, nonBlank.size()); i++) {
            edges.add(nonBlank.get(i));
            edges.add(nonBlank.get(nonBlank.size() - 1 - i));
        }
        return new ArrayList<>(edges);
    }

    private static boolean isPageNumber(String line) {
        return PAGE_NUMBER.matcher(line.strip()).matches();
    }

    /** Comparison key: lower case, digits as '#', single spaces; long lines (body text) never match. */
    private static String key(String line) {
        String stripped = line.strip();
        if (stripped.isEmpty() || stripped.length() > MAX_LINE_LENGTH) {
            return "";
        }
        String normalized = DIGITS.matcher(stripped.toLowerCase(Locale.ROOT)).replaceAll("#");
        return SPACES.matcher(normalized).replaceAll(" ");
    }

    private static List<String> lines(String page) {
        return List.of(page.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1));
    }
}
