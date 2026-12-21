package io.github.chxragsaxena.pullwise.backend.api;

import io.github.chxragsaxena.pullwise.backend.auth.User;
import io.github.chxragsaxena.pullwise.backend.review.Event;
import io.github.chxragsaxena.pullwise.backend.review.Finding;
import io.github.chxragsaxena.pullwise.backend.review.PullRequest;
import io.github.chxragsaxena.pullwise.backend.review.Review;
import io.github.chxragsaxena.pullwise.backend.review.Rule;
import io.github.chxragsaxena.pullwise.backend.service.FindingDetail;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

// The JSON shapes of docs/api.md, built as ordered maps. Keep them in sync with the frontend.
public class Dtos {

  // RFC 3339 in UTC, to the second, like "2025-01-02T03:04:05Z".
  static String time(Instant t) {
    return t == null ? null : t.truncatedTo(ChronoUnit.SECONDS).toString();
  }

  static Map<String, Object> summary(Review r) {
    PullRequest pr = r.pullRequest;
    Map<String, Object> prMap = new LinkedHashMap<>();
    prMap.put("owner", pr.owner);
    prMap.put("repo", pr.repo);
    prMap.put("number", pr.number);
    prMap.put("title", pr.title);
    prMap.put("author", pr.author);
    prMap.put("url", pr.url);
    prMap.put("headSha", pr.headSha);
    prMap.put("filesChanged", pr.filesChanged);
    prMap.put("additions", pr.additions);
    prMap.put("deletions", pr.deletions);

    Map<String, Object> counts = new LinkedHashMap<>();
    counts.put("critical", r.counts.critical);
    counts.put("high", r.counts.high);
    counts.put("medium", r.counts.medium);
    counts.put("suggestion", r.counts.suggestion);

    Map<String, Object> out = new LinkedHashMap<>();
    out.put("id", r.id);
    out.put("status", r.status.value);
    out.put("pullRequest", prMap);
    out.put("counts", counts);
    out.put("createdAt", time(r.createdAt));
    out.put("completedAt", time(r.completedAt));
    return out;
  }

  static Map<String, Object> review(Review r) {
    Map<String, Object> out = summary(r);
    Map<String, Object> error = null;
    if (r.error != null) {
      error = new LinkedHashMap<>();
      error.put("code", r.error.code());
      error.put("message", r.error.message());
    }
    out.put("error", error);
    List<Object> findings = new ArrayList<>();
    for (Finding f : r.findings) {
      findings.add(finding(f));
    }
    out.put("findings", findings);
    return out;
  }

  static Map<String, Object> finding(Finding f) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("id", f.id);
    out.put("skillId", f.skillId);
    out.put("skillName", f.skillName);
    out.put("checkId", f.checkId);
    out.put("checkTitle", f.checkTitle);
    out.put("source", f.source);
    out.put("severity", f.severity);
    out.put("confidence", f.confidence);
    out.put("file", f.file);
    out.put("line", f.line > 0 ? f.line : null);
    out.put("endLine", f.endLine > 0 ? f.endLine : null);
    out.put("evidence", f.evidence);
    out.put("found", f.found);
    out.put("why", f.why);
    out.put("improvement", f.improvement);
    out.put("lessonId", f.lesson.isEmpty() ? null : f.lesson);
    return out;
  }

  static Map<String, Object> findingDetail(FindingDetail d) {
    Map<String, Object> out = finding(d.finding());
    Map<String, Object> lesson = null;
    if (d.lesson() != null) {
      lesson = new LinkedHashMap<>();
      lesson.put("id", d.lesson().id());
      lesson.put("markdown", d.lesson().markdown());
    }
    out.put("lesson", lesson);
    return out;
  }

  static Map<String, Object> event(Event e) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("status", e.status().value);
    out.put("message", e.message());
    out.put("at", time(e.at()));
    return out;
  }

  static Map<String, Object> rule(Rule r) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("id", r.id());
    out.put("title", r.title());
    out.put("instructions", r.instructions());
    out.put("severity", r.severity());
    out.put("enabled", r.enabled());
    return out;
  }

  static Map<String, Object> user(User u) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("id", u.id());
    out.put("login", u.githubLogin());
    out.put("name", u.name());
    out.put("avatarUrl", u.avatarUrl());
    return out;
  }
}
