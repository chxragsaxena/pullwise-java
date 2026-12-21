package io.github.chxragsaxena.pullwise.backend.github;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

// Stops reading after max bytes, so a huge download cannot fill memory.
public class LimitedInputStream extends FilterInputStream {

  private long left;

  public LimitedInputStream(InputStream in, long max) {
    super(in);
    this.left = max;
  }

  @Override
  public int read() throws IOException {
    if (left <= 0) {
      return -1;
    }
    int b = super.read();
    if (b >= 0) {
      left--;
    }
    return b;
  }

  @Override
  public int read(byte[] buffer, int offset, int length) throws IOException {
    if (left <= 0) {
      return -1;
    }
    int n = super.read(buffer, offset, (int) Math.min(length, left));
    if (n > 0) {
      left -= n;
    }
    return n;
  }
}
