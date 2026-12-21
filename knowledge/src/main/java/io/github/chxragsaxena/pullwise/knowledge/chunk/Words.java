package io.github.chxragsaxena.pullwise.knowledge.chunk;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

// Turns text into lowercase words for keyword search.
public class Words {

  static final int MIN_TERM_LENGTH = 3;
  static final int MAX_SEARCH_WORDS = 600;

  // Common English words that say nothing about code.
  static final Set<String> STOP_WORDS = Set.of(
      "the", "and", "for", "with", "this", "that", "are", "was", "were", "from", "into", "what",
      "which", "who", "how", "does", "did", "can", "could", "should", "would", "where", "when",
      "why", "there", "their", "they", "its", "use", "used", "uses", "using", "any", "all", "not",
      "has", "have", "had", "you", "your", "about", "than", "then", "also", "but", "out", "get",
      "tell", "show");

  // "CohereEmbedder" gives cohereembedder, cohere, embedder: the whole name and its parts.
  public static List<String> words(String text) {
    List<String> out = new ArrayList<>();
    for (String run : runs(text)) {
      String whole = run.replace("_", "").toLowerCase();
      List<String> parts = splitIdentifier(run);
      if (parts.size() > 1 && whole.length() >= MIN_TERM_LENGTH) {
        out.add(whole);
      }
      out.addAll(parts);
    }
    return out;
  }

  // Breaks text at anything that is not a letter, digit or underscore.
  static List<String> runs(String text) {
    List<String> out = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    for (char c : text.toCharArray()) {
      if (Character.isLetterOrDigit(c) || c == '_') {
        current.append(c);
      } else if (current.length() > 0) {
        out.add(current.toString());
        current.setLength(0);
      }
    }
    if (current.length() > 0) {
      out.add(current.toString());
    }
    return out;
  }

  // Cuts an identifier at underscores, camelCase, acronyms ("HTTPServer") and digits.
  static List<String> splitIdentifier(String id) {
    List<String> parts = new ArrayList<>();
    StringBuilder current = new StringBuilder();
    char[] chars = id.toCharArray();
    for (int i = 0; i < chars.length; i++) {
      char c = chars[i];
      if (c == '_') {
        addPart(parts, current);
        continue;
      }
      if (i > 0 && current.length() > 0) {
        char prev = chars[i - 1];
        boolean upperAfterLower = Character.isUpperCase(c) && Character.isLowerCase(prev);
        boolean acronymEnds = Character.isUpperCase(c) && Character.isUpperCase(prev)
            && i + 1 < chars.length && Character.isLowerCase(chars[i + 1]);
        boolean digitChange = Character.isDigit(c) != Character.isDigit(prev);
        if (upperAfterLower || acronymEnds || digitChange) {
          addPart(parts, current);
        }
      }
      current.append(c);
    }
    addPart(parts, current);
    return parts;
  }

  private static void addPart(List<String> parts, StringBuilder current) {
    if (current.length() > 0) {
      parts.add(current.toString().toLowerCase());
      current.setLength(0);
    }
  }

  // The words of a text, space separated and capped, as stored for keyword search.
  public static String searchText(String text) {
    List<String> all = words(text);
    if (all.size() > MAX_SEARCH_WORDS) {
      all = all.subList(0, MAX_SEARCH_WORDS);
    }
    return String.join(" ", all);
  }

  // The distinct, meaningful words of a search query.
  public static List<String> queryTerms(String query) {
    Set<String> terms = new LinkedHashSet<>();
    for (String word : words(query)) {
      if (word.length() >= MIN_TERM_LENGTH && !STOP_WORDS.contains(word)) {
        terms.add(word);
      }
    }
    return new ArrayList<>(terms);
  }
}
