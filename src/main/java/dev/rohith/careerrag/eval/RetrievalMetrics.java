package dev.rohith.careerrag.eval;

import java.util.List;
import java.util.Locale;

/**
 * Standard IR metrics, computed against a golden set where each question lists the source files
 * (path substrings) that contain its answer.
 */
public final class RetrievalMetrics {

    private RetrievalMetrics() {}

    public static boolean isRelevant(String sourcePath, List<String> relevantPatterns) {
        String p = norm(sourcePath);
        for (String r : relevantPatterns) if (p.contains(norm(r))) return true;
        return false;
    }

    /** 1/rank of the first relevant result, 0 if none in the list. */
    public static double reciprocalRank(List<String> retrievedPaths, List<String> relevant) {
        for (int i = 0; i < retrievedPaths.size(); i++) {
            if (isRelevant(retrievedPaths.get(i), relevant)) return 1.0 / (i + 1);
        }
        return 0;
    }

    /** Fraction of the relevant sources that appear at least once in the results. */
    public static double recall(List<String> retrievedPaths, List<String> relevant) {
        if (relevant.isEmpty()) return 0;
        int found = 0;
        for (String r : relevant) {
            for (String p : retrievedPaths) {
                if (isRelevant(p, List.of(r))) {
                    found++;
                    break;
                }
            }
        }
        return (double) found / relevant.size();
    }

    public static boolean hit(List<String> retrievedPaths, List<String> relevant) {
        return reciprocalRank(retrievedPaths, relevant) > 0;
    }

    /** Share of expected key terms that appear in the generated answer. */
    public static double keywordCoverage(String answer, List<String> mustMention) {
        if (mustMention == null || mustMention.isEmpty()) return Double.NaN;
        String a = answer.toLowerCase(Locale.ROOT);
        long n = mustMention.stream().filter(k -> a.contains(k.toLowerCase(Locale.ROOT))).count();
        return (double) n / mustMention.size();
    }

    public static double percentile(List<Long> values, double pct) {
        if (values.isEmpty()) return 0;
        List<Long> sorted = values.stream().sorted().toList();
        int idx = (int) Math.ceil(pct / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(idx, sorted.size() - 1)));
    }

    private static String norm(String s) {
        return s.replace('\\', '/').toLowerCase(Locale.ROOT);
    }
}
