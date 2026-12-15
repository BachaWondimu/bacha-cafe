package cafe;

import static cafe.Application.*;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@Profile("auth")
@RestController
@RequestMapping("/api/v1/auth")
class Auth {
  final JdbcTemplate db;
  final JwtEncoder encoder;
  final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder(11);

  Auth(JdbcTemplate db, SecretKeySpec key) {
    this.db = db;
    encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
  }

  @Bean
  org.springframework.boot.ApplicationRunner bootstrap() {
    return args -> {
      for (String role : List.of("STAFF", "ADMIN")) {
        String pass = System.getenv(role + "_PASSWORD");
        if (pass != null && pass.length() >= 12)
          db.update(
              "insert into users values(?,?,?,?) on conflict do nothing",
              UUID.randomUUID(),
              role.toLowerCase(Locale.ROOT) + "@cafe.local",
              bcrypt.encode(pass),
              role);
      }
    };
  }

  record Credentials(String email, String password) {
    String normalized() {
      check(
          email != null
              && email.length() <= 254
              && email.matches("[^@\\s]+@[^@\\s]+\\.[^@\\s]+")
              && password != null
              && password.length() >= 10
              && password.getBytes(StandardCharsets.UTF_8).length <= 72,
          400,
          "Check email and password length");
      return email.toLowerCase(Locale.ROOT);
    }
  }

  record Refresh(String refreshToken) {}

  @PostMapping("/register")
  @Transactional
  Map<String, Object> register(@RequestBody Credentials c) {
    var email = c.normalized();
    check(!email.endsWith("@cafe.local"), 400, "Reserved domain");
    var id = UUID.randomUUID();
    db.update("insert into users values(?,?,?,'CUSTOMER')", id, email, bcrypt.encode(c.password));
    return issue(id);
  }

  @PostMapping("/login")
  Map<String, Object> login(@RequestBody Credentials c) {
    var rows = db.queryForList("select * from users where email=?", c.normalized());
    check(
        !rows.isEmpty()
            && bcrypt.matches(c.password, (String) rows.getFirst().get("password_hash")),
        401,
        "Invalid login");
    return issue((UUID) rows.getFirst().get("id"));
  }

  String hash(Refresh r) {
    check(r.refreshToken != null, 400, "Missing token");
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(r.refreshToken.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  @PostMapping("/refresh")
  @Transactional
  Map<String, Object> refresh(@RequestBody Refresh r) {
    var ids =
        db.queryForList(
            "delete from sessions where hash=? and expires>now() returning uid",
            UUID.class,
            hash(r));
    check(!ids.isEmpty(), 401, "Session expired");
    return issue(ids.getFirst());
  }

  @PostMapping("/logout")
  void logout(@RequestBody Refresh r) {
    db.update("delete from sessions where hash=?", hash(r));
  }

  @GetMapping("/me")
  Map<String, Object> me(@AuthenticationPrincipal Jwt j) {
    return profile(uid(j));
  }

  Map<String, Object> profile(UUID id) {
    return db.queryForMap("select id,email,role from users where id=?", id);
  }

  Map<String, Object> issue(UUID id) {
    var u = profile(id);
    var now = Instant.now();
    var claims =
        JwtClaimsSet.builder()
            .issuer("bacha-cafe")
            .subject(id.toString())
            .issuedAt(now)
            .expiresAt(now.plusSeconds(900))
            .claim("role", u.get("role"))
            .build();
    var jwt =
        encoder.encode(
            JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims));
    var raw = UUID.randomUUID().toString() + UUID.randomUUID();
    db.update(
        "insert into sessions values(?,?,now()+interval '7 days')", hash(new Refresh(raw)), id);
    return Map.of("user", u, "accessToken", jwt.getTokenValue(), "refreshToken", raw);
  }
}
