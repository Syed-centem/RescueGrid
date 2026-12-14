package com.rescuegrid.core.dsa;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;

/**
 * Prefix tree with bounded Damerau-Levenshtein edit distance indexing every loaded street,
 * intersection, landmark, and hospital for instant typo-tolerant lookup.
 */
public class LocationSearchTrie {

    public record LocationEntry(String label, String kind, double lat, double lng) {
    }

    public record SearchMatch(String label, String kind, double lat, double lng, int editDistance, boolean prefixMatch) {
    }

    private static final class TrieNode {
        final Map<Character, TrieNode> children = new HashMap<>();
        final List<LocationEntry> entries = new ArrayList<>();
    }

    private volatile TrieNode root = new TrieNode();
    private volatile List<LocationEntry> allEntries = List.of();
    private final LongAdder searchQueries = new LongAdder();

    public synchronized void rebuild(List<LocationEntry> entries) {
        TrieNode newRoot = new TrieNode();
        Map<String, LocationEntry> dedup = new LinkedHashMap<>();
        for (LocationEntry entry : entries) {
            if (entry.label() == null || entry.label().isBlank()) {
                continue;
            }
            String norm = normalize(entry.label());
            dedup.putIfAbsent(norm + "|" + entry.kind(), entry);
        }
        List<LocationEntry> unique = new ArrayList<>(dedup.values());
        for (LocationEntry entry : unique) {
            insertIntoTrie(newRoot, normalize(entry.label()), entry);
            // Also index individual words (e.g. "Van Ness Ave" -> "ness", "ucsf")
            for (String token : normalize(entry.label()).split("\\s+")) {
                if (token.length() >= 3) {
                    insertIntoTrie(newRoot, token, entry);
                }
            }
        }
        this.root = newRoot;
        this.allEntries = List.copyOf(unique);
    }

    private static void insertIntoTrie(TrieNode rootNode, String key, LocationEntry entry) {
        TrieNode curr = rootNode;
        for (int i = 0; i < key.length(); i++) {
            curr = curr.children.computeIfAbsent(key.charAt(i), c -> new TrieNode());
        }
        if (!curr.entries.contains(entry)) {
            curr.entries.add(entry);
        }
    }

    public List<SearchMatch> search(String query, int limit) {
        searchQueries.increment();
        if (query == null || query.isBlank()) {
            return allEntries.stream()
                    .limit(limit)
                    .map(e -> new SearchMatch(e.label(), e.kind(), e.lat(), e.lng(), 0, true))
                    .toList();
        }
        String q = normalize(query);
        Map<String, SearchMatch> results = new LinkedHashMap<>();

        // 1. Exact Trie prefix traversal
        TrieNode curr = root;
        for (int i = 0; i < q.length() && curr != null; i++) {
            curr = curr.children.get(q.charAt(i));
        }
        if (curr != null) {
            List<LocationEntry> prefixHits = new ArrayList<>();
            collectSubtree(curr, prefixHits, limit * 2);
            for (LocationEntry e : prefixHits) {
                results.putIfAbsent(e.label(), new SearchMatch(e.label(), e.kind(), e.lat(), e.lng(), 0, true));
            }
        }

        // 2. Bounded Damerau-Levenshtein fallback (max distance 2) for typo tolerance
        if (results.size() < limit) {
            int maxDist = q.length() <= 4 ? 1 : 2;
            List<SearchMatch> fuzzy = new ArrayList<>();
            for (LocationEntry entry : allEntries) {
                if (results.containsKey(entry.label())) {
                    continue;
                }
                String normLabel = normalize(entry.label());
                if (normLabel.contains(q)) {
                    fuzzy.add(new SearchMatch(entry.label(), entry.kind(), entry.lat(), entry.lng(), 0, false));
                    continue;
                }
                int bestWordDist = Integer.MAX_VALUE;
                for (String token : normLabel.split("\\s+")) {
                    if (Math.abs(token.length() - q.length()) <= maxDist) {
                        bestWordDist = Math.min(bestWordDist, damerauLevenshtein(q, token, maxDist));
                    }
                }
                if (bestWordDist <= maxDist) {
                    fuzzy.add(new SearchMatch(entry.label(), entry.kind(), entry.lat(), entry.lng(), bestWordDist, false));
                }
            }
            fuzzy.sort(Comparator.comparingInt(SearchMatch::editDistance).thenComparing(SearchMatch::label));
            for (SearchMatch m : fuzzy) {
                if (results.size() >= limit) {
                    break;
                }
                results.putIfAbsent(m.label(), m);
            }
        }

        return results.values().stream().limit(limit).toList();
    }

    private static void collectSubtree(TrieNode node, List<LocationEntry> out, int cap) {
        if (out.size() >= cap) {
            return;
        }
        for (LocationEntry e : node.entries) {
            out.add(e);
            if (out.size() >= cap) {
                return;
            }
        }
        for (TrieNode child : node.children.values()) {
            collectSubtree(child, out, cap);
            if (out.size() >= cap) {
                return;
            }
        }
    }

    public static int damerauLevenshtein(String a, String b, int maxLimit) {
        int n = a.length();
        int m = b.length();
        if (Math.abs(n - m) > maxLimit) {
            return maxLimit + 1;
        }
        int[][] dp = new int[n + 1][m + 1];
        for (int i = 0; i <= n; i++) dp[i][0] = i;
        for (int j = 0; j <= m; j++) dp[0][j] = j;

        for (int i = 1; i <= n; i++) {
            int rowMin = Integer.MAX_VALUE;
            for (int j = 1; j <= m; j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                int val = Math.min(Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1), dp[i - 1][j - 1] + cost);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    val = Math.min(val, dp[i - 2][j - 2] + cost);
                }
                dp[i][j] = val;
                rowMin = Math.min(rowMin, val);
            }
            if (rowMin > maxLimit) {
                return maxLimit + 1;
            }
        }
        return dp[n][m];
    }

    private static String normalize(String s) {
        return s.toLowerCase().trim().replaceAll("\\s+", " ");
    }

    public int getIndexedCount() {
        return allEntries.size();
    }

    public long getSearchQueries() {
        return searchQueries.sum();
    }
}
