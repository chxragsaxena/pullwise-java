package io.github.chxragsaxena.pullwise.backend.ai;

import java.util.List;

// Answers free-form questions with plain text.
public interface Chatter {
  String chat(String system, List<ChatMessage> messages) throws Exception;
}
