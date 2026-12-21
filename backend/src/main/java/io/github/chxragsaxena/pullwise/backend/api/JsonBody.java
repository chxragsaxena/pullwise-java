package io.github.chxragsaxena.pullwise.backend.api;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.io.InputStream;

// Reads a size-limited application/json body holding exactly one JSON value.
public class JsonBody {

  private static final ObjectMapper json = new ObjectMapper()
      .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
      .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);

  public static <T> T read(HttpServletRequest request, int maxBytes, Class<T> type) {
    String contentType = request.getContentType() == null ? "" : request.getContentType().split(";", 2)[0].strip();
    if (!contentType.equals("application/json")) {
      throw new ApiException(415, "unsupported_media_type", "Send the request as application/json.");
    }

    byte[] body;
    try (InputStream in = request.getInputStream()) {
      body = in.readNBytes(maxBytes + 1);
    } catch (Exception e) {
      throw new ApiException(400, "invalid_request", "The request body is not valid JSON.");
    }
    if (body.length > maxBytes) {
      throw new ApiException(413, "request_too_large", "The request body is too large.");
    }

    try {
      T value = json.readValue(body, type);
      if (value == null) {
        throw new ApiException(400, "invalid_request", "The request body is not valid JSON.");
      }
      return value;
    } catch (ApiException e) {
      throw e;
    } catch (Exception e) {
      if (e.getMessage() != null && e.getMessage().startsWith("Trailing token")) {
        throw new ApiException(400, "invalid_request", "The request body must contain a single JSON value.");
      }
      throw new ApiException(400, "invalid_request", "The request body is not valid JSON.");
    }
  }
}
