package com.example.planningpoker.security;

import com.example.planningpoker.config.PasswordProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Base64;

/**
 * Hashes PINs and recovery codes: {@code BCrypt(base64(HMAC-SHA256(pepper, secret)))}.
 * The pepper lives in the environment, not next to the room file, so a leaked file alone cannot be
 * brute-forced offline (a 6-digit PIN has only 10^6 candidates). The HMAC output is a fixed 44 characters,
 * which also keeps BCrypt below its 72-byte input limit.
 */
@Component
public class PasswordHasher {

  private final BCryptPasswordEncoder enc;
  private final byte[] pepper;

  @Autowired
  public PasswordHasher(PasswordProperties props) {
    this(props.getPepper(), props.getBcryptCost());
  }

  public PasswordHasher(String pepper, int bcryptCost) {
    this.enc = new BCryptPasswordEncoder(bcryptCost);
    String p = pepper == null ? "" : pepper;
    // HMAC needs a non-empty key; an empty pepper degrades to a constant key (startup rejects that outside tests).
    this.pepper = p.isEmpty() ? new byte[] {0} : p.getBytes(StandardCharsets.UTF_8);
  }

  public String hash(String raw) {
    return enc.encode(prehash(raw));
  }

  /** False for a blank hash: a missing hash never matches anything. */
  public boolean matches(String raw, String hash) {
    if (hash == null || hash.isBlank()) return false;
    return enc.matches(prehash(raw), hash);
  }

  private String prehash(String raw) {
    try {
      Mac mac = Mac.getInstance("HmacSHA256");
      mac.init(new SecretKeySpec(pepper, "HmacSHA256"));
      byte[] out = mac.doFinal((raw == null ? "" : raw).getBytes(StandardCharsets.UTF_8));
      return Base64.getEncoder().encodeToString(out);
    } catch (GeneralSecurityException e) {
      throw new IllegalStateException("HMAC-SHA256 unavailable", e);
    }
  }
}
