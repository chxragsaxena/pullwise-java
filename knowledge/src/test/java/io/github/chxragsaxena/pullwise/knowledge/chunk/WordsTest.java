package io.github.chxragsaxena.pullwise.knowledge.chunk;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class WordsTest {

  @Test
  void identifiersAreSplitAndKeptWhole() {
    assertEquals("cohereembedder cohere embedder", String.join(" ", Words.words("CohereEmbedder")));
    assertEquals("embedv5pro embed v 5 pro", String.join(" ", Words.words("embed_v5_pro")));
    assertEquals("httpserver http server", String.join(" ", Words.words("HTTPServer")));
    assertEquals("internal embed cohere go", String.join(" ", Words.words("internal/embed/cohere.go")));
    assertEquals("retry", String.join(" ", Words.words("retry")));
    assertEquals("", String.join(" ", Words.words("")));
  }

  @Test
  void queryTermsDropFillerShortAndRepeatedWords() {
    assertEquals("llm embedding model api",
        String.join(" ", Words.queryTerms("Which LLM does it use? The embedding model, the Embedding API")));
    assertEquals("work", String.join(" ", Words.queryTerms("how does it work")));
  }

  @Test
  void searchTextIsCapped() {
    StringBuilder sb = new StringBuilder();
    for (int i = 0; i < 5000; i++) {
      sb.append("word").append(i).append(' ');
    }
    assertEquals(Words.MAX_SEARCH_WORDS, Words.searchText(sb.toString()).split(" ").length);
  }
}
