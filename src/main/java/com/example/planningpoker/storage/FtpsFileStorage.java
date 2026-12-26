package com.example.planningpoker.storage;

import com.example.planningpoker.config.AppStorageProperties;
import org.apache.commons.net.ftp.FTP;
import org.apache.commons.net.ftp.FTPFile;
import org.apache.commons.net.ftp.FTPReply;
import org.apache.commons.net.ftp.FTPSClient;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

import java.nio.charset.StandardCharsets;

/**
 * Short-lived FTPS operations: connect -> login -> do work -> logout/disconnect.
 * This is resilient on platforms where idle sockets are killed (mobile sleep, PaaS).
 */
public class FtpsFileStorage implements FileStorage {

  private final Supplier<FTPSClient> clientSupplier;
  private final AppStorageProperties.Ftps cfg;

  public FtpsFileStorage(Supplier<FTPSClient> clientSupplier, AppStorageProperties.Ftps cfg) {
    this.clientSupplier = Objects.requireNonNull(clientSupplier);
    this.cfg = Objects.requireNonNull(cfg);
  }

  private String base() {
    var b = cfg.getBaseDir();
    if (b == null || b.isBlank()) return "";
    // normalize: no trailing slash; always forward slashes
    b = b.replace('\\', '/');
    if (b.startsWith("/")) b = b.substring(1);
    if (b.endsWith("/")) b = b.substring(0, b.length() - 1);
    return b;
  }

  private String join(String... parts) {
    StringBuilder sb = new StringBuilder();
    for (String p : parts) {
      if (p == null || p.isBlank()) continue;
      String x = p.replace('\\', '/');
      if (x.startsWith("/")) x = x.substring(1);
      if (x.endsWith("/")) x = x.substring(0, x.length() - 1);
      if (sb.length() > 0) sb.append('/');
      sb.append(x);
    }
    return sb.toString();
  }

  /** Connects, logs in, enters passive mode, switches to binary + secure data channel. */
  private FTPSClient open() throws IOException {
    FTPSClient c = clientSupplier.get();
    try {
      int soTimeout = cfg.getSoTimeoutMs() == null ? 15_000 : cfg.getSoTimeoutMs();
      int dataTimeout = cfg.getDataTimeoutMs() == null ? 20_000 : cfg.getDataTimeoutMs();
      c.setConnectTimeout(soTimeout);
      c.setDefaultTimeout(soTimeout);
      c.setDataTimeout(java.time.Duration.ofMillis(dataTimeout));
      c.connect(cfg.getHost(), cfg.getPort());
      if (!c.login(cfg.getUser(), cfg.getPass())) {
        throw new IOException("FTPS login failed for user " + cfg.getUser());
      }

      // Always use passive; works behind NAT/reverse proxies.
      c.enterLocalPassiveMode();

      // Protect data channel (TLS on data connection as well).
      c.execPBSZ(0);
      c.execPROT("P");

      // Use binary for JSON/blobs.
      c.setFileType(FTP.BINARY_FILE_TYPE);

      // Ensure UTF-8 listing/paths if enabled.
      if (cfg.isUseUtf8()) {
       c.setControlEncoding(StandardCharsets.UTF_8.name());
      }

      // Change into base directory if configured.
      String b = base();
      if (!b.isEmpty()) {
        // create the base directory chain if missing
        ensureDirs(c, b);
        if (!c.changeWorkingDirectory("/" + b)) {
          throw new IOException("changeWorkingDirectory failed for base: " + b);
        }
      }

      return c;
    } catch (IOException e) {
      safeClose(c);
      throw e;
    }
  }

  private static void safeClose(FTPSClient c) {
    if (c == null) return;
    try { if (c.isConnected()) { c.logout(); c.disconnect(); } } catch (IOException ignore) {}
  }

  private static void ensureDirs(FTPSClient c, String path) throws IOException {
    // path like "data/rooms/a/b"
    String[] parts = path.replace('\\','/').split("/");
    String cur = "";
    for (String p : parts) {
      if (p == null || p.isBlank()) continue;
      cur = cur.isEmpty() ? p : (cur + "/" + p);
      // Try to cd; if fail, try to create then cd.
      if (!c.changeWorkingDirectory("/" + cur)) {
        if (!c.makeDirectory("/" + cur)) {
          // Allow concurrent "already exists".
          // Try to cd again right after.
        }
        if (!c.changeWorkingDirectory("/" + cur)) {
          throw new IOException("Cannot create or enter directory: " + cur);
        }
      }
    }
  }

  @Override
  public void putBytes(String remotePath, byte[] bytes) throws IOException {
    Objects.requireNonNull(remotePath, "remotePath");
    if (bytes == null) bytes = new byte[0];

    FTPSClient c = open();
    try {
      ensureParentDirs(remotePath, c);
      try (var in = new ByteArrayInputStream(bytes)) {
        if (!c.storeFile(remotePath, in)) {
          throw new IOException("storeFile failed for " + remotePath + " - reply: " + c.getReplyString());
        }
      }
    } finally {
      safeClose(c);
    }
  }

  /** One connection: tmp file, then rename sequence. A failure leaves either the old file or the backup readable. */
  @Override
  public void writeAtomically(String remotePath, byte[] bytes, java.util.function.Predicate<byte[]> currentIsGood)
      throws IOException {
    Objects.requireNonNull(remotePath, "remotePath");
    FTPSClient c = open();
    try {
      ensureParentDirs(remotePath, c);
      AtomicWrite.run(new AtomicWrite.Ops() {
        @Override public boolean store(String path, byte[] data) throws IOException {
          try (var in = new ByteArrayInputStream(data)) { return c.storeFile(path, in); }
        }
        @Override public boolean exists(String path) throws IOException {
          return read(path) != null;
        }
        @Override public byte[] read(String path) throws IOException {
          var out = new ByteArrayOutputStream();
          if (c.retrieveFile(path, out)) return out.toByteArray();
          if (c.getReplyCode() == 550 && absent(c, path)) return null; // not found
          throw new IOException("retrieveFile failed for " + path + " - reply: " + c.getReplyCode());
        }
        @Override public boolean rename(String from, String to) throws IOException { return c.rename(from, to); }
        @Override public boolean delete(String path) throws IOException {
          if (c.deleteFile(path)) return true;
          if (c.getReplyCode() == 550 && absent(c, path)) return false;
          throw new IOException("deleteFile failed for " + path + " - reply: " + c.getReplyCode());
        }
      }, remotePath, bytes == null ? new byte[0] : bytes, currentIsGood);
    } finally {
      safeClose(c);
    }
  }

  @Override
  public byte[] getBytes(String remotePath) throws IOException {
    Objects.requireNonNull(remotePath, "remotePath");
    FTPSClient c = open();
    try (var out = new ByteArrayOutputStream(4096)) {
      var is = c.retrieveFileStream(remotePath);
      if (is == null) {
        // No transfer started, so there is no pending command to complete (that would block until the timeout).
        if (c.getReplyCode() == 550 && absent(c, remotePath)) return null; // not found
        throw new IOException("retrieveFileStream failed for " + remotePath + " - reply: " + c.getReplyCode());
      }
      is.transferTo(out);
      is.close();
      if (!c.completePendingCommand()) {
        throw new IOException("retrieveFileStream completePendingCommand failed for " + remotePath);
      }
      return out.toByteArray();
    } finally {
      safeClose(c);
    }
  }

  @Override
  public boolean delete(String remotePath) throws IOException {
    Objects.requireNonNull(remotePath, "remotePath");
    FTPSClient c = open();
    try {
      if (c.deleteFile(remotePath)) return true;
      if (c.getReplyCode() == 550 && absent(c, remotePath)) return false; // not found: nothing to delete
      throw new IOException("deleteFile failed for " + remotePath + " - reply: " + c.getReplyCode());
    } finally {
      safeClose(c);
    }
  }

  /**
   * 550 means "not found" but also "permission denied". Only a fresh, successful listing of the directory that does
   * not contain the file confirms that it is really absent; anything else counts as an error, never as "not found".
   */
  private static boolean absent(FTPSClient c, String path) throws IOException {
    String norm = path.replace('\\', '/');
    int slash = norm.lastIndexOf('/');
    String dir = slash < 0 ? "." : (slash == 0 ? "/" : norm.substring(0, slash));
    String name = slash < 0 ? norm : norm.substring(slash + 1);
    FTPFile[] files = c.listFiles(dir);
    if (!FTPReply.isPositiveCompletion(c.getReplyCode())) {
      throw new IOException("listing failed for " + dir + " - reply: " + c.getReplyCode());
    }
    if (files != null) {
      for (FTPFile f : files) if (f != null && name.equals(f.getName())) return false;
    }
    return true;
  }

  @Override
  public List<String> list(String dirPath) throws IOException {
    String d = (dirPath == null || dirPath.isBlank()) ? "." : dirPath;
    FTPSClient c = open();
    try {
      FTPFile[] files = c.listFiles(d);
      // An empty array is only an empty directory when the server said so; a failed listing must not look empty.
      if (!FTPReply.isPositiveCompletion(c.getReplyCode())) {
        throw new IOException("listing failed for " + d + " - reply: " + c.getReplyCode());
      }
      List<String> out = new ArrayList<>();
      if (files != null) {
        for (FTPFile f : files) {
          if (f == null) continue;
          if (f.isFile()) out.add(f.getName());
        }
      }
      return out;
    } finally {
      safeClose(c);
    }
  }

  @Override
  public void ensureParentDirs(String remotePath) throws IOException {
    FTPSClient c = open();
    try {
      ensureParentDirs(remotePath, c);
    } finally {
      safeClose(c);
    }
  }

  private void ensureParentDirs(String remotePath, FTPSClient c) throws IOException {
    String norm = remotePath.replace('\\','/');
    int idx = norm.lastIndexOf('/');
    if (idx < 0) return;
    String parent = norm.substring(0, idx);
    if (parent.isBlank()) return;
    // parent is relative to base(); we are already cd'ed into base().
    ensureDirs(c, join(base(), parent));
  }
}
