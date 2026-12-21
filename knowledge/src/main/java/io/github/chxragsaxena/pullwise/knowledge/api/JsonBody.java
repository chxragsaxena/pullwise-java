package io.github.chxragsaxena.pullwise.knowledge.api;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import java.io.InputStream;

// Reads a size-limited JSON body strictly: unknown fields (like "tenant") are an error.
public class JsonBody {

  private static final ObjectMapper strict = new ObjectMapper()
      .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
      .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
      .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);

  public static <T> T read(HttpServletRequest request, int maxBytes, Class<T> type) throws ApiException {
    byte[] body;
    try (InputStream in = request.getInputStream()) {
      body = in.readNBytes(maxBytes + 1);
    } catch (Exception e) {
      throw new ApiException(400, "invalid_request", "The request body could not be read.");
    }
    if (body.length > maxBytes) {
      throw new ApiException(413, "too_large", "The request body is larger than " + maxBytes + " bytes.");
    }

    try {
      T value = strict.readValue(body, type);
      if (value == null) {
        throw new ApiException(400, "invalid_request", "The request body is not valid JSON for this endpoint.");
      }
      return value;
    } catch (com.fasterxml.jackson.databind.exc.MismatchedInputException e) {
      if (e.getMessage() != null && e.getMessage().startsWith("Trailing token")) {
        throw new ApiException(400, "invalid_request", "The request body must hold a single JSON object.");
      }
      throw new ApiException(400, "invalid_request", "The request body is not valid JSON for this endpoint.");
    } catch (ApiException e) {
      throw e;
    } catch (Exception e) {
      throw new ApiException(400, "invalid_request", "The request body is not valid JSON for this endpoint.");
    }
  }
}
