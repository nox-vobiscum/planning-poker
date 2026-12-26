package com.example.planningpoker.storage;

import java.io.IOException;
import java.util.List;

/** Minimal storage abstraction used by the app. */
public interface FileStorage {
  /** Uploads/overwrites the file at remotePath (relative to base). */
  void putBytes(String remotePath, byte[] bytes) throws IOException;

  /**
   * Replaces the file crash-safely over one connection: writes {@code remotePath + ".tmp"}, moves the current
   * file to {@code remotePath + ".bak"} (only if {@code currentIsGood} accepts it, so a damaged file never replaces a
   * good backup), then renames the temp file into place (see {@link AtomicWrite}).
   */
  void writeAtomically(String remotePath, byte[] bytes, java.util.function.Predicate<byte[]> currentIsGood) throws IOException;

  /** Returns the bytes of the file or null if not found. */
  byte[] getBytes(String remotePath) throws IOException;

  /** Deletes the file if present. Returns true when it existed; throws if it could not be deleted. */
  boolean delete(String remotePath) throws IOException;

  /** Lists plain file names in a directory (no recursion). Empty list if none. */
  List<String> list(String dirPath) throws IOException;

  /** Ensures the parent directories for a path exist. */
  void ensureParentDirs(String remotePath) throws IOException;
}
